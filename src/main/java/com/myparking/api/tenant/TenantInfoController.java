package com.myparking.api.tenant;

import com.myparking.api.shared.security.Permissions;
import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * {@code GET /tenant/info}: a prova do roteamento (T3.3). O slug devolvido é LIDO NO BANCO da
 * Empresa (tenant_metadata), e não repetido da Sessão: com uma Sessão na demo-a, a resposta
 * só diz "demo-a" se a consulta de fato chegou ao parking_demo_a.
 */
@RestController
@PreAuthorize(Permissions.MANAGER) // seguro por padrão: as leituras ampliam no método (RN-14)
public class TenantInfoController {

    /** O que o banco da Empresa diz sobre si mesmo. */
    public record TenantInfoResponse(String tenantSlug, Instant provisionedAt) {
    }

    private final TenantMetadataRepository repository;

    public TenantInfoController(TenantMetadataRepository repository) {
        this.repository = repository;
    }

    @PreAuthorize(Permissions.TENANT_MEMBER)
    @GetMapping("/tenant/info")
    public TenantInfoResponse info() {
        TenantMetadata metadata = repository.getSingle();
        return new TenantInfoResponse(metadata.getTenantSlug(), metadata.getProvisionedAt());
    }
}
