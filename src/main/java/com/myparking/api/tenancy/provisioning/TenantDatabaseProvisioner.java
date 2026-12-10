package com.myparking.api.tenancy.provisioning;

import com.myparking.api.tenancy.TenantDatabaseNames;
import com.myparking.api.tenancy.migration.TenantMigrator;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.postgresql.PGConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Cria a estrutura de banco de uma Empresa no servidor das Empresas, conectado como
 * {@code parking_provisioner} (ADR 0004). Cada passo consulta o catálogo antes de agir, então
 * rodar de novo depois de uma falha retoma de onde parou (idempotência, base do reprocessamento).
 *
 * <p><b>Nomes no SQL.</b> DDL não aceita parâmetro {@code ?} para identificadores. Os nomes chegam
 * num {@link TenantDatabaseNames}, que só existe se passou pela lista permitida
 * ({@code ^parking_[a-z0-9_]{1,50}$}), e ainda vão entre aspas duplas ({@link #quote}): duas
 * camadas. Já os <i>valores</i> nas consultas ao catálogo vão sempre por {@code ?}.
 *
 * <p><b>Sem herança</b> (decisão da T2.4b): o provisionador recebe o login da Empresa com
 * {@code SET TRUE, INHERIT FALSE}. Ele pode <i>assumir</i> esse papel quando pede
 * ({@code SET ROLE}), mas não ganha automaticamente os privilégios dele: por padrão, não entra nos
 * bancos das Empresas. É defesa em profundidade, não uma parede: com o ADMIN que o PostgreSQL 16+
 * lhe dá sobre os logins que criou, a credencial do provisionador ainda consegue, de propósito,
 * conceder-se acesso ou redefinir uma senha (testado na T2.4b). Por isso ela precisa ser bem
 * guardada (ADR 0004, "o provisionador continua poderoso").
 */
@Component
public class TenantDatabaseProvisioner {

    private static final Logger log = LoggerFactory.getLogger(TenantDatabaseProvisioner.class);

    /** Máximo de conexões simultâneas do login de cada Empresa (P1). */
    static final int CONNECTION_LIMIT = 10;

    /** As migrations dos bancos das Empresas (T2.3). O Flyway do Spring Boot não lê esta pasta. */
    static final String TENANT_MIGRATIONS = TenantMigrator.LOCATION;

    private final DataSource dataSource;
    private final ProvisioningProperties properties;

    public TenantDatabaseProvisioner(
            @Qualifier(ProvisionerDataSourceConfig.PROVISIONER_DATA_SOURCE) DataSource dataSource,
            ProvisioningProperties properties) {
        this.dataSource = dataSource;
        this.properties = properties;
    }

    /**
     * Provisiona o banco da Empresa, do login às tabelas. A senha é a que será guardada
     * (criptografada) no cadastro da Empresa; se o login já existir, ela é redefinida para esta.
     *
     * <p>Recebe o slug, e não os nomes: os nomes são derivados aqui, então o slug gravado na
     * {@code tenant_metadata} sempre corresponde ao banco em que é gravado.
     */
    public void provision(String slug, String password) {
        TenantDatabaseNames names = TenantDatabaseNames.fromSlug(slug);
        String database = names.databaseName();
        String login = names.username();

        // Passos 1 a 4, como parking_provisioner. Sem pool: a conexão é fechada de verdade no fim do try.
        try (Connection connection = dataSource.getConnection()) {
            // CREATE DATABASE não pode rodar dentro de uma transação: cada comando se confirma sozinho.
            connection.setAutoCommit(true);

            ensureLogin(connection, login, password);
            grantRoleToProvisioner(connection, login);
            ensureDatabase(connection, database, login);
            restrictConnect(connection, database, login);
            verifyNoPublicPrivileges(connection, database);
        } catch (SQLException e) {
            throw new TenantProvisioningException("Falha ao provisionar o banco " + database, e);
        }

        // Passos 5 e 6, como o login da EMPRESA: as tabelas nascem com ela como dona.
        migrate(names, password);
        recordMetadata(names, slug, password);
    }

    /**
     * Passo 5: o Flyway, configurado por código (o do Spring Boot só conhece o autenticador), aplica
     * as migrations conectado como o login da Empresa. Cada banco tem a sua flyway_schema_history:
     * numa nova tentativa, só o que falta é aplicado.
     */
    private void migrate(TenantDatabaseNames names, String password) {
        try {
            Flyway.configure()
                    .dataSource(properties.jdbcUrl(names.databaseName()), names.username(), password)
                    .locations(TENANT_MIGRATIONS)
                    .load()
                    .migrate();
            log.info("Migrations aplicadas no banco {}", names.databaseName());
        } catch (FlywayException e) {
            throw new TenantProvisioningException("Falha nas migrations do banco " + names.databaseName(), e);
        }
    }

    /**
     * Passo 6: grava o slug na tabela de uma linha só. Se a linha já existe com o mesmo slug, é uma
     * retomada; com outro slug, o banco é de outra Empresa e o provisionamento para.
     */
    private void recordMetadata(TenantDatabaseNames names, String slug, String password) {
        String database = names.databaseName();
        try (Connection connection = DriverManager.getConnection(
                properties.jdbcUrl(database), names.username(), password)) {
            // O slug vai por ?, como valor (T2.3). ON CONFLICT: a 2ª rodada não falha na chave primária.
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO tenant_metadata (tenant_slug) VALUES (?) ON CONFLICT (id) DO NOTHING")) {
                insert.setString(1, slug);
                insert.executeUpdate();
            }
            String recorded;
            try (Statement select = connection.createStatement();
                 ResultSet resultSet = select.executeQuery("SELECT tenant_slug FROM tenant_metadata")) {
                recorded = resultSet.next() ? resultSet.getString(1) : null;
            }
            if (!slug.equals(recorded)) {
                throw new TenantProvisioningException(
                        "O banco " + database + " já está registrado para outra Empresa");
            }
        } catch (SQLException e) {
            throw new TenantProvisioningException("Falha ao gravar os metadados no banco " + database, e);
        }
    }

    /** Passo 1: cria o login (ou ajusta o existente) e define a senha, enviada só em hash. */
    private void ensureLogin(Connection connection, String login, String password) throws SQLException {
        if (exists(connection, "SELECT 1 FROM pg_roles WHERE rolname = ?", login)) {
            execute(connection, "ALTER ROLE " + quote(login) + " LOGIN CONNECTION LIMIT " + CONNECTION_LIMIT);
            log.info("Login {} já existia: limite reaplicado e senha redefinida", login);
        } else {
            execute(connection, "CREATE ROLE " + quote(login) + " LOGIN CONNECTION LIMIT " + CONNECTION_LIMIT);
            log.info("Login {} criado", login);
        }
        // O driver calcula o hash SCRAM-SHA-256 aqui na API e envia ALTER USER ... PASSWORD 'SCRAM-SHA-256$...'.
        // A senha em texto puro não chega ao servidor: nem no log de comandos, nem no log de erros.
        connection.unwrap(PGConnection.class).alterUserPassword(login, password.toCharArray(), "scram-sha-256");
    }

    /**
     * Passo 2: SET TRUE permite o {@code SET ROLE} e o {@code CREATE DATABASE ... OWNER}; INHERIT FALSE
     * impede o provisionador de herdar o acesso ao banco. Repetir o GRANT só gera um NOTICE.
     */
    private void grantRoleToProvisioner(Connection connection, String login) throws SQLException {
        execute(connection, "GRANT " + quote(login) + " TO CURRENT_USER WITH SET TRUE, INHERIT FALSE");
    }

    /** Passo 3: cria o banco, cujo dono é o login da Empresa. Se ele já existir, confere o dono. */
    private void ensureDatabase(Connection connection, String database, String login) throws SQLException {
        String owner = queryString(connection,
                "SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname = ?", database);
        if (owner == null) {
            execute(connection, "CREATE DATABASE " + quote(database) + " OWNER " + quote(login));
            log.info("Banco {} criado", database);
        } else if (!owner.equals(login)) {
            // Não "adota" um banco alheio: um nome igual com outro dono é sinal de erro, não de retomada.
            throw new TenantProvisioningException(
                    "O banco " + database + " já existe e pertence a outro login");
        } else {
            log.info("Banco {} já existia", database);
        }
    }

    /**
     * Passo 4: tira o acesso de PUBLIC (todos os logins do servidor) e deixa só o da Empresa.
     * Sem herança, só o dono pode mexer nas permissões do banco, então o provisionador assume o
     * papel dele durante estes comandos. Sem o SET ROLE, o REVOKE não faz nada e só emite um
     * WARNING (visto no experimento da T2.4b): por isso a conferência do passo seguinte.
     */
    private void restrictConnect(Connection connection, String database, String login) throws SQLException {
        execute(connection, "SET ROLE " + quote(login));
        try {
            execute(connection, "REVOKE ALL ON DATABASE " + quote(database) + " FROM PUBLIC");
            // O dono já tem CONNECT; o GRANT explícito documenta a regra e sobrevive a mudanças de dono.
            execute(connection, "GRANT CONNECT ON DATABASE " + quote(database) + " TO " + quote(login));
        } finally {
            execute(connection, "RESET ROLE");
        }
    }

    /** Confere no catálogo, e não pela ausência de erro, que PUBLIC não tem nenhum privilégio no banco. */
    private void verifyNoPublicPrivileges(Connection connection, String database) throws SQLException {
        // datacl nulo significa "privilégios padrão", que incluem CONNECT para PUBLIC: o acldefault cobre
        // esse caso. No aclexplode, grantee = 0 é o PUBLIC.
        boolean publicHasPrivileges = exists(connection, """
                SELECT 1
                  FROM pg_database d, aclexplode(coalesce(d.datacl, acldefault('d', d.datdba))) acl
                 WHERE d.datname = ? AND acl.grantee = 0
                """, database);
        if (publicHasPrivileges) {
            throw new TenantProvisioningException("PUBLIC ainda tem privilégios no banco " + database);
        }
    }

    private static boolean exists(Connection connection, String sql, String value) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, value);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next();
            }
        }
    }

    private static String queryString(Connection connection, String sql, String value) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, value);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getString(1) : null;
            }
        }
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    /** Identificador entre aspas duplas, com aspas internas dobradas (a regra do SQL). */
    static String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }
}
