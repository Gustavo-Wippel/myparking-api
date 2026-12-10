package com.myparking.api.tenancy.migration;

import com.myparking.api.platform.TenantConnectionView;
import com.myparking.api.tenancy.crypto.CredentialCipher;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.springframework.stereotype.Component;

/**
 * Aplica as migrations das Empresas ({@value #LOCATION}) no banco de UMA Empresa, conectado como o
 *  login dela (as tabelas continuam com ela como dona), na subida (T3.4). O provisionamento usa a
 * mesma pasta.
 *
 * <p>Conexão direta, sem pool e sem a verificação de integridade (decisão b da T3.4): a migration só
 * mexe na estrutura, que é a mesma em todas as Empresas; não serve dados. Se um dia houver migration
 * que grave dados de UMA Empresa, isto precisa ser revisto.
 *
 * <p>O que o Flyway faz por baixo, em cada banco:
 * <ul>
 *   <li>pega um <i>advisory lock</i> do Postgres: se duas instâncias subirem juntas, uma migra e a
 *       outra espera, e nenhuma migration roda duas vezes;</li>
 *   <li>valida as migrations já aplicadas pelo <i>checksum</i> (alguém editou uma V antiga? recusa);</li>
 *   <li>aplica só as que faltam, registrando cada uma na {@code flyway_schema_history} daquele banco.</li>
 * </ul>
 */
@Component
public class TenantMigrator {

    /** A pasta das migrations das Empresas. O Flyway automático do Boot só lê a do autenticador. */
    public static final String LOCATION = "classpath:db/migration/tenant";

    /** O que aconteceu num banco: quantas migrations rodaram agora e em que versão ele ficou. */
    public record Result(int executed, String version) {
    }

    private final CredentialCipher cipher;

    public TenantMigrator(CredentialCipher cipher) {
        this.cipher = cipher;
    }

    public Result migrate(TenantConnectionView tenant) {
        String password = cipher.decrypt(tenant.dbPasswordEncrypted(), tenant.slug());
        MigrateResult result = Flyway.configure()
                // connectTimeout: banco fora do ar falha em 10 s, sem pendurar a subida.
                // Sem socketTimeout: uma migration longa não pode ser cortada no meio.
                .dataSource(tenant.jdbcUrl() + "?ApplicationName=myparking-migration&connectTimeout=10",
                        tenant.dbUsername(), password)
                .locations(LOCATION)
                .load()
                .migrate();
        String version = result.targetSchemaVersion != null ? result.targetSchemaVersion : result.initialSchemaVersion;
        return new Result(result.migrationsExecuted, version);
    }
}
