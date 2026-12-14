package com.myparking.api.tenancy.migration;

import com.myparking.api.platform.TenantConnectionView;
import com.myparking.api.tenancy.TenantAvailability;
import com.myparking.api.tenancy.TenantRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Na subida, aplica as migrations em toda Empresa ACTIVE, uma de cada vez (T3.4, D8 opção A).
 *
 * <p><b>Quando:</b> é um {@link ApplicationRunner}, então roda DEPOIS que a API já está de pé e a
 * porta 8080 aberta (decisão do Gustavo: a subida não espera N bancos). Consequência aceita: nos
 * primeiros segundos, uma requisição pode chegar a um banco ainda na versão anterior. Em produção, a
 * <i>readiness probe</i> só libera o tráfego depois dos runners.
 *
 * <p><b>Falha isolada:</b> uma Empresa que falha (banco fora do ar, migration com erro, checksum
 * alterado) fica indisponível SÓ nesta instância até a próxima inicialização (ADR 0006), e o runner
 * segue para a próxima. Uma Empresa quebrada nunca impede as outras de subir.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10) // depois do AdminBootstrap; antes do que usa os bancos das Empresas (as demos do dev)
public class TenantMigrationRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(TenantMigrationRunner.class);

    private final TenantRegistry registry;
    private final TenantMigrator migrator;
    private final TenantAvailability availability;

    public TenantMigrationRunner(TenantRegistry registry, TenantMigrator migrator, TenantAvailability availability) {
        this.registry = registry;
        this.migrator = migrator;
        this.availability = availability;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<TenantConnectionView> tenants = registry.findActiveConnections();
        log.info("Migrations das Empresas: {} Empresa(s) ACTIVE", tenants.size());
        List<String> versions = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (TenantConnectionView tenant : tenants) {
            // A Empresa no MDC: os logs do Flyway também saem com [demo-a].
            MDC.put("tenant", tenant.slug());
            try {
                TenantMigrator.Result result = migrator.migrate(tenant);
                versions.add(result.version());
                log.info("Empresa {}: {} migration(s) aplicada(s), versão {}", tenant.slug(),
                        result.executed(), result.version());
            } catch (RuntimeException e) {
                failed.add(tenant.slug());
                availability.markUnavailable(tenant.slug());
                log.error("Empresa {}: migrations falharam; indisponível nesta instância até a próxima "
                        + "inicialização (ADR 0006)", tenant.slug(), e);
            } finally {
                MDC.remove("tenant");
            }
        }
        if (failed.isEmpty()) {
            log.info("Migrations das Empresas concluídas: {} ok, 0 falharam, versão {}", versions.size(),
                    versions.stream().distinct().toList());
        } else {
            log.warn("Migrations das Empresas concluídas: {} ok, {} falharam {}, versão {}", versions.size(),
                    failed.size(), failed, versions.stream().distinct().toList());
        }
    }
}
