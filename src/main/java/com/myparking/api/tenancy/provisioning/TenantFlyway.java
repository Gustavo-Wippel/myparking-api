package com.myparking.api.tenancy.provisioning;

import com.myparking.api.tenancy.TenantDatabaseNames;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;

/**
 * As migrations dos bancos das Empresas, sempre como o papel DONO (ADR 0021), no provisionamento e na
 * subida.
 *
 * <p><b>Como o dono, se ele não tem login?</b> A conexão é aberta pelo {@code parking_provisioner}, que
 * recebeu o papel dono com {@code SET TRUE}, e já nasce assumindo o dono: o parâmetro {@code options}
 * do driver manda {@code -c role=parking_<slug>_owner} no pacote de abertura da conexão, e o Postgres
 * executa o equivalente a um {@code SET ROLE} antes do primeiro comando. Vale para TODA conexão que o
 * Flyway abrir (ele pode abrir mais de uma), o que um {@code SET ROLE} num callback não garante.
 *
 * <p>Resultado: as tabelas nascem com o dono como dono, e os privilégios padrão do dono
 * ({@code ALTER DEFAULT PRIVILEGES}, feitos no provisionamento) as liberam para o login da aplicação.
 */
@Component
public class TenantFlyway {

    /** A pasta das migrations das Empresas. O Flyway automático do Boot só lê a do autenticador. */
    public static final String LOCATION = "classpath:db/migration/tenant";

    private final ProvisioningProperties properties;

    public TenantFlyway(ProvisioningProperties properties) {
        this.properties = properties;
    }

    /** Aplica as migrations que faltam no banco da Empresa, pela URL informada. */
    public MigrateResult migrate(String jdbcUrl, TenantDatabaseNames names) {
        return Flyway.configure()
                .dataSource(asOwner(jdbcUrl, names))
                .locations(LOCATION)
                .load()
                .migrate();
    }

    /**
     * Conexões ao banco da Empresa abertas pelo provisionador e já como o papel dono. Sem pool: cada
     * {@code getConnection()} abre uma conexão nova, fechada de verdade no {@code close()}.
     *
     * <p>O nome do dono entra num texto ({@code -c role=...}) e não num {@code ?}: ele vem de um
     * {@link TenantDatabaseNames}, que só existe se passou pela lista permitida (só minúsculas, números e
     * {@code _}), então não há espaço nem aspas para escapar.
     */
    public DataSource asOwner(String jdbcUrl, TenantDatabaseNames names) {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setUrl(jdbcUrl);
        dataSource.setUser(properties.username());
        dataSource.setPassword(properties.password());
        dataSource.setOptions("-c role=" + names.ownerRole());
        return dataSource;
    }
}
