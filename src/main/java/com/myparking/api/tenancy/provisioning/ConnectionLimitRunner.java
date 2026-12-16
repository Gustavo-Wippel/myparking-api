package com.myparking.api.tenancy.provisioning;

import com.myparking.api.platform.TenantConnectionView;
import com.myparking.api.tenancy.TenancySettings;
import com.myparking.api.tenancy.TenantRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Na subida, reaplica o {@code CONNECTION LIMIT} ({@code N × pool + folga}, ADR 0022) no login da
 * aplicação de toda Empresa provisionada, inclusive as suspensas: se o número de instâncias mudou, os
 * logins antigos ficariam com o limite velho, e uma suspensa reativada depois também.
 *
 * <p>Como o {@code TenantMigrationRunner}, roda depois que a API está de pé e uma falha não para nada:
 * com o servidor das Empresas fora do ar, a API sobe (ADR 0002) e o limite fica para a próxima subida.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 9) // antes das migrations (+10): ajusta o limite antes de abrir conexões
public class ConnectionLimitRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ConnectionLimitRunner.class);

    private final TenantRegistry registry;
    private final TenantDatabaseProvisioner provisioner;
    private final TenancySettings settings;

    public ConnectionLimitRunner(TenantRegistry registry, TenantDatabaseProvisioner provisioner,
                                 TenancySettings settings) {
        this.registry = registry;
        this.provisioner = provisioner;
        this.settings = settings;
    }

    @Override
    public void run(ApplicationArguments args) {
        int limit = settings.connectionLimit();
        List<String> changed = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (TenantConnectionView tenant : registry.findProvisionedConnections()) {
            try {
                if (provisioner.applyConnectionLimit(tenant.dbUsername(), limit)) {
                    changed.add(tenant.slug());
                }
            } catch (RuntimeException e) {
                failed.add(tenant.slug());
                log.warn("Empresa {}: o limite de conexões não foi aplicado ({})", tenant.slug(), e.getMessage());
            }
        }
        log.info("Limite de conexões das Empresas: {} por login ({} instância(s) × {} + {}); ajustadas {}, falhas {}",
                limit, settings.instances(), TenancySettings.POOL_SIZE, TenancySettings.HEADROOM, changed, failed);
    }
}
