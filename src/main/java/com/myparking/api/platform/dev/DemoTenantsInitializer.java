package com.myparking.api.platform.dev;

import com.myparking.api.platform.Tenant;
import com.myparking.api.platform.TenantProvisioningService;
import com.myparking.api.platform.TenantRepository;
import com.myparking.api.platform.TenantStatus;
import com.myparking.api.platform.dto.CreateTenantRequest;
import com.myparking.api.shared.error.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Empresas de demonstração do perfil {@code dev} (T2.7, RF-10): {@code demo-a} e {@code demo-b},
 * criadas pelo MESMO fluxo do {@code POST /platform/tenants} (o {@link TenantProvisioningService}),
 * nunca por um atalho (SQL direto, script do container). Assim a demonstração exercita o caminho
 * real: se o provisionamento quebrar, ela quebra também.
 *
 * <p>{@code @Profile("dev")}: o bean só existe com o perfil dev ativo. Em qualquer outro ambiente,
 * nem é criado.
 *
 * <p>Só cria o que não existe. Uma demo que já existe e não está ACTIVE (a API subiu antes do
 * {@code postgres-tenants}, por exemplo) fica como está, com um aviso: o reprocessamento é manual
 * (decisão 2a da T2.7), pelo {@code POST /platform/tenants/{id}/reprocess}.
 *
 * <p>Nenhuma falha aqui derruba a API (ADR 0002: ela sobe mesmo sem o servidor das Empresas). Um
 * provisionamento que falha termina FAILED, como no endpoint.
 */
@Component
@Profile("dev")
public class DemoTenantsInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoTenantsInitializer.class);

    /** Dados fictícios. Os CNPJs têm dígitos verificadores válidos, mas não pertencem a ninguém. */
    static final List<CreateTenantRequest> DEMO_TENANTS = List.of(
            new CreateTenantRequest("Estacionamento Demo A", "demo-a", "11222333009138"),
            new CreateTenantRequest("Estacionamento Demo B", "demo-b", "11222333009219"));

    private final TenantProvisioningService provisioningService;
    private final TenantRepository repository;

    public DemoTenantsInitializer(TenantProvisioningService provisioningService, TenantRepository repository) {
        this.provisioningService = provisioningService;
        this.repository = repository;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (CreateTenantRequest demo : DEMO_TENANTS) {
            try {
                ensure(demo);
            } catch (RuntimeException e) {
                log.error("Falha ao preparar a Empresa de demonstração {}; a API segue no ar", demo.slug(), e);
            }
        }
    }

    private void ensure(CreateTenantRequest demo) {
        Optional<Tenant> existing = repository.findBySlug(demo.slug());
        if (existing.isPresent()) {
            Tenant tenant = existing.get();
            if (tenant.getStatus() != TenantStatus.ACTIVE) {
                log.warn("Empresa de demonstração {} está {}; reprocesse pelo POST /platform/tenants/{}/reprocess",
                        tenant.getSlug(), tenant.getStatus(), tenant.getId());
            }
            return;
        }
        try {
            Tenant created = provisioningService.create(demo, Tenant.SYSTEM);
            log.info("Empresa de demonstração {} criada: {}", created.getSlug(), created.getStatus());
        } catch (ApiException e) {
            // 409 TENANT_ALREADY_EXISTS: outra instância criou no mesmo instante. Nada a fazer.
            log.info("Empresa de demonstração {} não criada: {}", demo.slug(), e.getBody().getDetail());
        }
    }
}
