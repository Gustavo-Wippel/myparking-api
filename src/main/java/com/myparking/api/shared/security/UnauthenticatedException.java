package com.myparking.api.shared.security;

import com.myparking.api.shared.error.ApiException;
import org.springframework.http.HttpStatus;

/**
 * 401 {@code UNAUTHENTICATED} (ADR 0015): sem Sessão, com a Sessão encerrada ou vencida, ou com um token
 * inválido. A resposta não diz qual dos casos (o motivo vai só para o log): para o front, todos levam à
 * tela de login.
 */
public class UnauthenticatedException extends ApiException {

    public UnauthenticatedException() {
        super(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Faça login para continuar.");
    }
}
