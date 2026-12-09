package com.myparking.api.tenant;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * {@code GET /tenant/info}: a prova do roteamento (T3.3). O slug devolvido é LIDO NO BANCO da
 * Empresa (tenant_metadata), e não repetido do header: com {@code X-Tenant-ID: demo-a}, a resposta
 * só diz "demo-a" se a consulta de fato chegou ao parking_demo_a.
 */
@RestController
public class TenantInfoController {

    /** O que o banco da Empresa diz sobre si mesmo. */
    public record TenantInfoResponse(String tenantSlug, Instant provisionedAt) {
    }

    private final TenantMetadataRepository repository;

    public TenantInfoController(TenantMetadataRepository repository) {
        this.repository = repository;
    }

    @GetMapping("/tenant/info")
    public TenantInfoResponse info() {
        TenantMetadata metadata = repository.getSingle();
        return new TenantInfoResponse(metadata.getTenantSlug(), metadata.getProvisionedAt());
    }
}
