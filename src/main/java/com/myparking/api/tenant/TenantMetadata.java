package com.myparking.api.tenant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

import java.time.Instant;

/**
 * A linha única da {@code tenant_metadata}, no banco de CADA Empresa (migration tenant V1): o
 * banco "diz de quem é". Primeira entidade da unidade de persistência das Empresas (T3.3).
 *
 * <p>{@code @Immutable}: a API só lê; quem grava é o provisionador (T2.4c).
 */
@Entity
@Immutable
@Table(name = "tenant_metadata")
public class TenantMetadata {

    /** Sempre {@code true}: o truque da tabela de uma linha só. */
    @Id
    private Boolean id;

    @Column(name = "tenant_slug", nullable = false)
    private String tenantSlug;

    @Column(name = "provisioned_at", nullable = false)
    private Instant provisionedAt;

    protected TenantMetadata() {
    }

    public String getTenantSlug() {
        return tenantSlug;
    }

    public Instant getProvisionedAt() {
        return provisionedAt;
    }
}
