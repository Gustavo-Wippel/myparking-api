package com.myparking.api.platform.dto;

import com.myparking.api.platform.Tenant;
import com.myparking.api.platform.TenantStatus;
import com.myparking.api.platform.TenantStatusHistory;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Uma Empresa com o histórico de status (RF-09), para o {@code GET /platform/tenants/{id}}. Mesma
 * allowlist do {@link TenantResponse}, mais o histórico: o admin vê o motivo de um FAILED sem
 * consultar o banco. O motivo já é resumido na gravação (sem senhas nem stack trace).
 */
public record TenantDetailResponse(
        UUID id,
        String slug,
        String name,
        String cnpj,
        TenantStatus status,
        Instant createdAt,
        Instant updatedAt,
        List<StatusChange> statusHistory) {

    /**
     * Uma mudança de status; {@code from} é nulo na primeira (o cadastro), e {@code changedBy} (o id do
     * Admin) é nulo quando a própria API mudou o status (o fim do provisionamento).
     */
    public record StatusChange(TenantStatus from, TenantStatus to, String reason, Instant changedAt,
                               UUID changedBy) {

        static StatusChange from(TenantStatusHistory history) {
            return new StatusChange(history.getPreviousStatus(), history.getNewStatus(),
                    history.getReason(), history.getChangedAt(), history.getChangedBy());
        }
    }

    /** Exige o histórico já carregado ({@code findWithStatusHistoryById}). */
    public static TenantDetailResponse from(Tenant tenant) {
        return new TenantDetailResponse(tenant.getId(), tenant.getSlug(), tenant.getName(), tenant.getCnpj(),
                tenant.getStatus(), tenant.getCreatedAt(), tenant.getUpdatedAt(),
                tenant.getStatusHistory().stream().map(StatusChange::from).toList());
    }
}
