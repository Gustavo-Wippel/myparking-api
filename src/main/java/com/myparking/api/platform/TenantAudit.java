package com.myparking.api.platform;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * O log de auditoria das mudanças de status (logger "audit"), além do histórico no banco (RF-09).
 * Compartilhado pelo provisionamento e pelo ciclo de vida (T4.1). Quem fez a mudança entra no
 * ciclo de autenticação.
 */
final class TenantAudit {

    private static final Logger audit = LoggerFactory.getLogger("audit");

    private TenantAudit() {
    }

    /**
     * Uma linha por transição. O {@code to} é explícito (e não lido da Empresa): no reprocessamento
     * de uma PROVISIONING parada, há duas transições na mesma transação.
     */
    static void transition(Tenant tenant, TenantStatus from, TenantStatus to, String reason) {
        var event = to == TenantStatus.FAILED || to == TenantStatus.SUSPENDED ? audit.atWarn() : audit.atInfo();
        event.addKeyValue("tenantId", tenant.getId())
                .addKeyValue("slug", tenant.getSlug())
                .addKeyValue("from", from)
                .addKeyValue("to", to)
                .addKeyValue("reason", reason)
                // A mensagem repete o essencial: no formato texto (dev), os campos não aparecem. O
                // motivo fica SÓ no campo: ele vem de quem chamou a API e, no texto, uma quebra de
                // linha nele forjaria uma linha de log (log injection, lição da T3.1).
                .log("Empresa {}: {} -> {}", tenant.getSlug(), from == null ? "(nova)" : from, to);
    }
}
