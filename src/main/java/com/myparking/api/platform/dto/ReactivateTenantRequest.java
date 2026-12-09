package com.myparking.api.platform.dto;

import jakarta.validation.constraints.Size;

/** Corpo OPCIONAL de {@code POST /platform/tenants/{id}/reactivate} (T4.1): o motivo não é exigido. */
public record ReactivateTenantRequest(

        @Size(max = 500, message = "Motivo deve ter no máximo {max} caracteres")
        String reason
) {
}
