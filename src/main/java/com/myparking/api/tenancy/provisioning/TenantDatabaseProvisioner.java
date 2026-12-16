package com.myparking.api.tenancy.provisioning;

import com.myparking.api.tenancy.TenancySettings;
import com.myparking.api.tenancy.TenantDatabaseNames;
import org.flywaydb.core.api.FlywayException;
import org.postgresql.PGConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Cria a estrutura de banco de uma Empresa no servidor das Empresas, conectado como
 * {@code parking_provisioner} (ADR 0004). Cada passo consulta o catálogo antes de agir, então
 * rodar de novo depois de uma falha retoma de onde parou (idempotência, base do reprocessamento).
 *
 * <p><b>Dois papéis por Empresa (ADR 0021).</b>
 * <ul>
 *   <li>{@code parking_<slug>_owner}, sem login: dono do banco e de todas as tabelas. Só as migrations
 *       agem como ele, pelo provisionador ({@link TenantFlyway}).</li>
 *   <li>{@code parking_<slug>_app}, com login: o que o pool usa. Lê e grava dados, e nada mais. Dono pode
 *       {@code DROP}, {@code ALTER} e {@code TRUNCATE}, e esses poderes não se tiram com {@code REVOKE}:
 *       por isso o login das requisições não pode ser o dono.</li>
 * </ul>
 *
 * <p><b>Nomes no SQL.</b> DDL não aceita parâmetro {@code ?} para identificadores. Os nomes chegam
 * num {@link TenantDatabaseNames}, que só existe se passou pela lista permitida
 * ({@code ^parking_[a-z0-9_]{1,51}$}), e ainda vão entre aspas duplas ({@link #quote}): duas
 * camadas. Já os <i>valores</i> nas consultas ao catálogo vão sempre por {@code ?}.
 *
 * <p><b>Sem herança</b> (decisão da T2.4b do plano 001): o provisionador recebe o papel dono com
 * {@code SET TRUE, INHERIT FALSE}. Ele pode <i>assumir</i> esse papel quando pede ({@code SET ROLE}),
 * mas não ganha automaticamente os privilégios dele. Desde o ADR 0021, ele CONECTA nos bancos das
 * Empresas (para rodar as migrations), mas sem assumir o dono não enxerga nenhuma tabela. É defesa em
 * profundidade, não uma parede: com o ADMIN que o PostgreSQL 16+ lhe dá sobre os papéis que criou, a
 * credencial do provisionador consegue, de propósito, conceder-se acesso (ADR 0004).
 */
@Component
public class TenantDatabaseProvisioner {

    private static final Logger log = LoggerFactory.getLogger(TenantDatabaseProvisioner.class);

    private final DataSource dataSource;
    private final ProvisioningProperties properties;
    private final TenantFlyway flyway;
    private final TenancySettings settings;

    public TenantDatabaseProvisioner(
            @Qualifier(ProvisionerDataSourceConfig.PROVISIONER_DATA_SOURCE) DataSource dataSource,
            ProvisioningProperties properties, TenantFlyway flyway, TenancySettings settings) {
        this.dataSource = dataSource;
        this.properties = properties;
        this.flyway = flyway;
        this.settings = settings;
    }

    /**
     * Provisiona o banco da Empresa, dos papéis às tabelas. A senha é a do login da aplicação, a que será
     * guardada (criptografada) no cadastro; se o login já existir, ela é redefinida para esta.
     *
     * <p>Recebe o slug, e não os nomes: os nomes são derivados aqui, então o slug gravado na
     * {@code tenant_metadata} sempre corresponde ao banco em que é gravado.
     */
    public void provision(String slug, String password) {
        TenantDatabaseNames names = TenantDatabaseNames.fromSlug(slug);
        String database = names.databaseName();

        // Passos 1 a 4, no banco administrativo. Sem pool: a conexão é fechada de verdade no fim do try.
        try (Connection connection = dataSource.getConnection()) {
            // CREATE DATABASE não pode rodar dentro de uma transação: cada comando se confirma sozinho.
            connection.setAutoCommit(true);

            ensureOwnerRole(connection, names.ownerRole());
            ensureAppLogin(connection, names.appLogin(), password);
            ensureDatabase(connection, database, names.ownerRole());
            restrictConnect(connection, database, names);
            verifyNoPublicPrivileges(connection, database);
        } catch (SQLException e) {
            throw new TenantProvisioningException("Falha ao provisionar o banco " + database, e);
        }

        // Passos 5 a 7, dentro do banco da Empresa, como o dono.
        String jdbcUrl = properties.jdbcUrl(database);
        grantDefaultPrivileges(jdbcUrl, names);
        migrate(jdbcUrl, names);
        lockDownAndRecordMetadata(jdbcUrl, names, slug);
    }

    /**
     * Reaplica o {@code CONNECTION LIMIT} no login da aplicação de uma Empresa já provisionada (ADR 0022):
     * N pode ter mudado desde o provisionamento. É um comando no SERVIDOR ({@code pg_roles}), sem abrir o
     * banco da Empresa. Devolve se mudou alguma coisa.
     *
     * @param login o login lido do cadastro; passa pela lista permitida antes de ir para o comando
     */
    public boolean applyConnectionLimit(String login, int limit) {
        String safeLogin = TenantDatabaseNames.requireSafeRoleName(login);
        try (Connection connection = dataSource.getConnection()) {
            Integer current;
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT rolconnlimit FROM pg_roles WHERE rolname = ?")) {
                statement.setString(1, safeLogin);
                try (ResultSet resultSet = statement.executeQuery()) {
                    current = resultSet.next() ? resultSet.getInt(1) : null;
                }
            }
            if (current == null) {
                throw new TenantProvisioningException("O login " + safeLogin + " não existe no servidor");
            }
            if (current == limit) {
                return false;
            }
            execute(connection, "ALTER ROLE " + quote(safeLogin) + " CONNECTION LIMIT " + limit);
            return true;
        } catch (SQLException e) {
            throw new TenantProvisioningException("Falha ao aplicar o limite de conexões de " + safeLogin, e);
        }
    }

    /**
     * Passo 1: o papel dono, SEM login. Ninguém conecta como ele, então ele não tem senha para vazar. O
     * provisionador o recebe com SET TRUE (pode assumi-lo: é o que o {@code CREATE DATABASE ... OWNER} e
     * as migrations exigem) e INHERIT FALSE (não herda o acesso dele). Repetir o GRANT só gera um NOTICE.
     */
    private void ensureOwnerRole(Connection connection, String owner) throws SQLException {
        if (exists(connection, "SELECT 1 FROM pg_roles WHERE rolname = ?", owner)) {
            execute(connection, "ALTER ROLE " + quote(owner) + " NOLOGIN");
            log.info("Papel {} já existia", owner);
        } else {
            execute(connection, "CREATE ROLE " + quote(owner) + " NOLOGIN");
            log.info("Papel dono {} criado", owner);
        }
        execute(connection, "GRANT " + quote(owner) + " TO CURRENT_USER WITH SET TRUE, INHERIT FALSE");
    }

    /**
     * Passo 2: o login da aplicação (ou ajusta o existente) e a senha, enviada só em hash. Não é dado ao
     * provisionador: ele nunca precisa agir como a aplicação, e o ADMIN que ganhou ao criá-lo basta para o
     * {@code ALTER ROLE}.
     */
    private void ensureAppLogin(Connection connection, String login, String password) throws SQLException {
        if (exists(connection, "SELECT 1 FROM pg_roles WHERE rolname = ?", login)) {
            execute(connection, "ALTER ROLE " + quote(login) + " LOGIN CONNECTION LIMIT " + settings.connectionLimit());
            log.info("Login {} já existia: limite reaplicado e senha redefinida", login);
        } else {
            execute(connection, "CREATE ROLE " + quote(login) + " LOGIN CONNECTION LIMIT " + settings.connectionLimit());
            log.info("Login {} criado", login);
        }
        // O driver calcula o hash SCRAM-SHA-256 aqui na API e envia ALTER USER ... PASSWORD 'SCRAM-SHA-256$...'.
        // A senha em texto puro não chega ao servidor: nem no log de comandos, nem no log de erros.
        connection.unwrap(PGConnection.class).alterUserPassword(login, password.toCharArray(), "scram-sha-256");
    }

    /** Passo 3: cria o banco, cujo dono é o papel dono. Se ele já existir, confere o dono. */
    private void ensureDatabase(Connection connection, String database, String owner) throws SQLException {
        String currentOwner = queryString(connection,
                "SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname = ?", database);
        if (currentOwner == null) {
            execute(connection, "CREATE DATABASE " + quote(database) + " OWNER " + quote(owner));
            log.info("Banco {} criado", database);
        } else if (!currentOwner.equals(owner)) {
            // Não "adota" um banco alheio: um nome igual com outro dono é sinal de erro, não de retomada.
            throw new TenantProvisioningException(
                    "O banco " + database + " já existe e pertence a outro papel");
        } else {
            log.info("Banco {} já existia", database);
        }
    }

    /**
     * Passo 4: tira o acesso de PUBLIC (todos os logins do servidor) e deixa o CONNECT só para o login da
     * aplicação e para o provisionador (ADR 0021: as migrations conectam como ele). Sem herança, só o dono
     * mexe nas permissões do banco, então o provisionador assume o papel dele durante estes comandos.
     * Dentro do {@code SET ROLE}, o CURRENT_USER é o dono; o SESSION_USER continua sendo o provisionador.
     */
    private void restrictConnect(Connection connection, String database, TenantDatabaseNames names)
            throws SQLException {
        execute(connection, "SET ROLE " + quote(names.ownerRole()));
        try {
            execute(connection, "REVOKE ALL ON DATABASE " + quote(database) + " FROM PUBLIC");
            execute(connection, "GRANT CONNECT ON DATABASE " + quote(database) + " TO " + quote(names.appLogin()));
            execute(connection, "GRANT CONNECT ON DATABASE " + quote(database) + " TO SESSION_USER");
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

    /**
     * Passo 5, ANTES da primeira migration: "toda tabela que o dono criar neste banco já nasce com DML para
     * a aplicação". Os privilégios padrão valem só para objetos futuros e só neste banco (ficam no
     * {@code pg_default_acl} dele): por isso a conexão é ao banco da Empresa, e não ao administrativo.
     * Sem TRUNCATE, REFERENCES, TRIGGER nem MAINTAIN: só o que as requisições usam.
     */
    private void grantDefaultPrivileges(String jdbcUrl, TenantDatabaseNames names) {
        try (Connection connection = flyway.asOwner(jdbcUrl, names).getConnection()) {
            execute(connection, "ALTER DEFAULT PRIVILEGES FOR ROLE " + quote(names.ownerRole())
                    + " IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO "
                    + quote(names.appLogin()));
        } catch (SQLException e) {
            throw new TenantProvisioningException(
                    "Falha nos privilégios padrão do banco " + names.databaseName(), e);
        }
    }

    /**
     * Passo 6: as migrations, como o dono ({@link TenantFlyway}). Cada banco tem a sua
     * flyway_schema_history: numa nova tentativa, só o que falta é aplicado.
     */
    private void migrate(String jdbcUrl, TenantDatabaseNames names) {
        try {
            flyway.migrate(jdbcUrl, names);
            log.info("Migrations aplicadas no banco {}", names.databaseName());
        } catch (FlywayException e) {
            throw new TenantProvisioningException("Falha nas migrations do banco " + names.databaseName(), e);
        }
    }

    /**
     * Passo 7, como o dono:
     * <ul>
     *   <li>tira da aplicação o que o privilégio padrão deu a mais: a {@code flyway_schema_history} é
     *       criada pelo PRÓPRIO Flyway, como o dono, e herdaria DML (a aplicação poderia apagar o histórico
     *       de migrations); a {@code tenant_metadata} fica só para leitura (a aplicação poderia trocar o
     *       slug e burlar a verificação de integridade);</li>
     *   <li>grava o slug na tabela de uma linha só. Se a linha já existe com o mesmo slug, é uma retomada;
     *       com outro slug, o banco é de outra Empresa e o provisionamento para.</li>
     * </ul>
     */
    private void lockDownAndRecordMetadata(String jdbcUrl, TenantDatabaseNames names, String slug) {
        String database = names.databaseName();
        try (Connection connection = flyway.asOwner(jdbcUrl, names).getConnection()) {
            String app = quote(names.appLogin());
            execute(connection, "REVOKE ALL ON flyway_schema_history FROM " + app);
            execute(connection, "REVOKE INSERT, UPDATE, DELETE ON tenant_metadata FROM " + app);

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
