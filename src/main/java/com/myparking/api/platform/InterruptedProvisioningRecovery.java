package com.myparking.api.platform;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Na inicialização, marca como FAILED as Empresas cujo provisionamento foi interrompido (T2.6,
 * decisão 1c). Uma queda da API entre a tx1 e a tx2 deixa a Empresa em PROVISIONING para sempre;
 * como toda queda termina numa nova inicialização, é aqui que ela é resolvida.
 *
 * <p>{@link ApplicationRunner}: roda uma vez, com o contexto do Spring pronto. A ordem mais alta
 * garante que rode antes de qualquer outro runner que provisione Empresas (as de demonstração, T2.7).
 *
 * <p>Uma falha aqui não derruba a API: o cadastro continua consultável, e a recuperação roda de
 * novo na próxima inicialização.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class InterruptedProvisioningRecovery implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(InterruptedProvisioningRecovery.class);

    private final TenantProvisioningService provisioningService;

    public InterruptedProvisioningRecovery(TenantProvisioningService provisioningService) {
        this.provisioningService = provisioningService;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            int failed = provisioningService.failInterruptedProvisioning();
            if (failed > 0) {
                log.warn("{} Empresa(s) com provisionamento interrompido marcada(s) como FAILED;"
                        + " reprocesse pelo POST /platform/tenants/{id}/reprocess", failed);
            }
        } catch (RuntimeException e) {
            log.error("Falha ao recuperar provisionamentos interrompidos; a API segue no ar", e);
        }
    }
}
