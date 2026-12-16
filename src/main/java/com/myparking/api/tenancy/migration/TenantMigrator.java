package com.myparking.api.tenancy.migration;

import com.myparking.api.platform.TenantConnectionView;
import com.myparking.api.tenancy.TenantDatabaseNames;
import com.myparking.api.tenancy.provisioning.TenantFlyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.springframework.stereotype.Component;

/**
 * Aplica as migrations das Empresas no banco de UMA Empresa, na subida (T3.4 do plano 001). Desde o
 * ADR 0021, como o papel DONO, pelo provisionador ({@link TenantFlyway}): o login da Empresa guardado no
 * cadastro é o da aplicação, que não cria nem altera tabelas.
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

    /** O que aconteceu num banco: quantas migrations rodaram agora e em que versão ele ficou. */
    public record Result(int executed, String version) {
    }

    private final TenantFlyway flyway;

    public TenantMigrator(TenantFlyway flyway) {
        this.flyway = flyway;
    }

    public Result migrate(TenantConnectionView tenant) {
        // connectTimeout: banco fora do ar falha em 10 s, sem pendurar a subida.
        // Sem socketTimeout: uma migration longa não pode ser cortada no meio.
        // logServerErrorDetail=false: o "Detail" do Postgres fica fora das exceções (plano 006, T2.3).
        MigrateResult result = flyway.migrate(
                tenant.jdbcUrl() + "?ApplicationName=myparking-migration&connectTimeout=10&logServerErrorDetail=false",
                TenantDatabaseNames.fromSlug(tenant.slug()));
        String version = result.targetSchemaVersion != null ? result.targetSchemaVersion : result.initialSchemaVersion;
        return new Result(result.migrationsExecuted, version);
    }
}
