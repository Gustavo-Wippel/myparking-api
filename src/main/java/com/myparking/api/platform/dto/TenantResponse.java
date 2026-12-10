package com.myparking.api.platform.dto;

import com.myparking.api.platform.Tenant;
import com.myparking.api.platform.TenantStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Uma Empresa como a plataforma a vê. Lista explícita de campos (allowlist): nada de senha, login
 * ou servidor do banco. Um campo novo na entidade só aparece aqui se alguém o acrescentar de
 * propósito; devolver a entidade direto vazaria tudo o que ela tiver.
 */
public record TenantResponse(
        UUID id,
        String slug,
        String name,
        String cnpj,
        TenantStatus status,
        Instant createdAt,
        Instant updatedAt) {

    public static TenantResponse from(Tenant tenant) {
        return new TenantResponse(tenant.getId(), tenant.getSlug(), tenant.getName(), tenant.getCnpj(),
                tenant.getStatus(), tenant.getCreatedAt(), tenant.getUpdatedAt());
    }
}
