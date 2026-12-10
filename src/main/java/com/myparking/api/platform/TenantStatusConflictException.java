package com.myparking.api.platform;

import com.myparking.api.shared.error.ConflictException;

/**
 * {@code 409 TENANT_STATUS_CONFLICT} (ADR 0005): uma transição fora do diagrama do ADR 0006, ou a
 * Empresa alterada por outra operação ao mesmo tempo (travamento otimista).
 */
public class TenantStatusConflictException extends ConflictException {

    public static final String CODE = "TENANT_STATUS_CONFLICT";

    public TenantStatusConflictException(String message) {
        super(CODE, message);
    }

    public TenantStatusConflictException(String message, Throwable cause) {
        super(CODE, message, cause);
    }

    /** Outra operação mudou a Empresa entre a leitura e a gravação (a {@code version} mudou). */
    static TenantStatusConflictException concurrentChange(Throwable cause) {
        return new TenantStatusConflictException(
                "A Empresa foi alterada por outra operação. Consulte o status e tente de novo.", cause);
    }
}
