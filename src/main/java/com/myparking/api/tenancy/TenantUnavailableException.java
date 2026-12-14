package com.myparking.api.tenancy;

import com.myparking.api.shared.error.UnavailableException;

/**
 * {@code 503 TENANT_UNAVAILABLE} (ADR 0005) vindo do roteamento: o banco da Empresa não respondeu,
 * recusou o login, ou falhou na verificação de integridade. O motivo técnico fica na causa (e no
 * log); o cliente recebe só a mensagem genérica.
 */
public class TenantUnavailableException extends UnavailableException {

    public static final String CODE = "TENANT_UNAVAILABLE";
    public static final String MESSAGE = "Esta Empresa está indisponível no momento.";

    /** Sem causa técnica: a Empresa não está ACTIVE, ou esta instância a deu como indisponível. */
    public TenantUnavailableException() {
        this(null);
    }

    public TenantUnavailableException(Throwable cause) {
        super(CODE, MESSAGE, cause);
    }
}
