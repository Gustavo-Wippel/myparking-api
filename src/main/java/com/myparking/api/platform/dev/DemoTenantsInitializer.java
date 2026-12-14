package com.myparking.api.platform.dev;

import com.myparking.api.platform.Tenant;
import com.myparking.api.platform.TenantProvisioningService;
import com.myparking.api.platform.TenantRepository;
import com.myparking.api.platform.TenantStatus;
import com.myparking.api.platform.auth.UserRegistrationService;
import com.myparking.api.platform.auth.UserRegistrationService.TenantRef;
import com.myparking.api.platform.auth.UserRepository;
import com.myparking.api.platform.dto.CreateTenantRequest;
import com.myparking.api.shared.error.ApiException;
import com.myparking.api.tenant.user.TenantRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Empresas de demonstração do perfil {@code dev} (T2.7, RF-10): {@code demo-a} e {@code demo-b},
 * criadas pelo MESMO fluxo do {@code POST /platform/tenants} (o {@link TenantProvisioningService}),
 * nunca por um atalho (SQL direto, script do container). Assim a demonstração exercita o caminho
 * real: se o provisionamento quebrar, ela quebra também.
 *
 * <p><b>O Gestor de cada uma</b> (plano 003, P6) nasce do mesmo jeito: pelo cadastro do Admin
 * ({@link UserRegistrationService}), com o Convite enviado ao Mailpit. Ninguém define a senha de outro,
 * nem no {@code dev}: quem for usar a demo abre o Mailpit ({@code localhost:8025}), segue o link e
 * define a senha.
 *
 * <p>{@code @Profile("dev")}: o bean só existe com o perfil dev ativo. Em qualquer outro ambiente,
 * nem é criado.
 *
 * <p>Só cria o que não existe. Uma demo que já existe e não está ACTIVE (a API subiu antes do
 * {@code postgres-tenants}, por exemplo) fica como está, com um aviso: o reprocessamento é manual
 * (decisão 2a da T2.7), pelo {@code POST /platform/tenants/{id}/reprocess}. O Gestor só é cadastrado
 * numa demo ACTIVE, e só se o e-mail dele ainda não existir.
 *
 * <p>Nenhuma falha aqui derruba a API (ADR 0002: ela sobe mesmo sem o servidor das Empresas). Um
 * provisionamento que falha termina FAILED, como no endpoint.
 *
 * <p>Roda por último: depois das migrations das Empresas que já existem ({@code TenantMigrationRunner}),
 * porque o cadastro do Gestor grava no banco delas.
 */
@Component
@Profile("dev")
@Order(Ordered.LOWEST_PRECEDENCE)
public class DemoTenantsInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoTenantsInitializer.class);

    /** Dados fictícios. Os CNPJs têm dígitos verificadores válidos, mas não pertencem a ninguém. */
    static final List<CreateTenantRequest> DEMO_TENANTS = List.of(
            new CreateTenantRequest("Estacionamento Demo A", "demo-a", "11222333009138"),
            new CreateTenantRequest("Estacionamento Demo B", "demo-b", "11222333009219"));

    private final TenantProvisioningService provisioningService;
    private final TenantRepository repository;
    private final UserRegistrationService registrations;
    private final UserRepository users;

    public DemoTenantsInitializer(TenantProvisioningService provisioningService, TenantRepository repository,
                                  UserRegistrationService registrations, UserRepository users) {
        this.provisioningService = provisioningService;
        this.repository = repository;
        this.registrations = registrations;
        this.users = users;
    }

    /** O e-mail fictício do Gestor de uma demo: {@code gestor@demo-a.myparking.local}. */
    static String managerEmail(String slug) {
        return "gestor@" + slug + ".myparking.local";
    }

    @Override
    public void run(ApplicationArguments args) {
        for (CreateTenantRequest demo : DEMO_TENANTS) {
            try {
                ensure(demo);
                ensureManager(demo.slug());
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

    /** O Gestor da demo, por Convite (P6), se ela está ACTIVE e ele ainda não existe. */
    private void ensureManager(String slug) {
        Optional<Tenant> tenant = repository.findBySlug(slug).filter(t -> t.getStatus() == TenantStatus.ACTIVE);
        String email = managerEmail(slug);
        if (tenant.isEmpty() || users.findByEmail(email).isPresent()) {
            return;
        }
        Tenant demo = tenant.get();
        registrations.register(new TenantRef(demo.getId(), demo.getSlug(), demo.getName()),
                "Gestor " + demo.getName(), email, TenantRole.MANAGER, Tenant.SYSTEM);
        log.info("Gestor da Empresa de demonstração {} convidado: o link está no Mailpit (localhost:8025)", slug);
    }
}
