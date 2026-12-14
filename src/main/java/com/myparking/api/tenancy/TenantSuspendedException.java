package com.myparking.api.tenancy;

import com.myparking.api.shared.error.ApiException;
import org.springframework.http.HttpStatus;

/**
 * {@code 403 TENANT_SUSPENDED} (ADR 0005): a Empresa existe e está suspensa. Vem do {@link TenantFilter},
 * numa rota de Empresa, e do login, só para quem acertou a senha (RN-03).
 */
public class TenantSuspendedException extends ApiException {

    public TenantSuspendedException() {
        super(HttpStatus.FORBIDDEN, "TENANT_SUSPENDED", "Esta Empresa está suspensa.");
    }
}
