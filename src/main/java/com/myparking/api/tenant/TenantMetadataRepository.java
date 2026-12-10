package com.myparking.api.tenant;

import org.springframework.data.jpa.repository.JpaRepository;

/** Repositório da unidade das Empresas: cada consulta vai ao banco da Empresa da requisição. */
public interface TenantMetadataRepository extends JpaRepository<TenantMetadata, Boolean> {

    /** A linha única ({@code id = true}). */
    default TenantMetadata getSingle() {
        return findById(true).orElseThrow(() -> new IllegalStateException("tenant_metadata vazia"));
    }
}
