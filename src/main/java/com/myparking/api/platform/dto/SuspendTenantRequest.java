package com.myparking.api.platform.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Corpo de {@code POST /platform/tenants/{id}/suspend} (T4.1): toda suspensão exige motivo (RN-13). */
public record SuspendTenantRequest(

        // 500: o tamanho da coluna tenant_status_history.reason.
        @NotBlank(message = "Motivo é obrigatório")
        @Size(max = 500, message = "Motivo deve ter no máximo {max} caracteres")
        String reason
) {
}
