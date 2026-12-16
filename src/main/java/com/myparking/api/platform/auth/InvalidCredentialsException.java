package com.myparking.api.platform.auth;

import com.myparking.api.shared.error.ApiException;
import org.springframework.http.HttpStatus;

/**
 * Toda falha de login (RN-03, ADR 0015): senha errada, e-mail inexistente, Convite ainda não aceito,
 * e-mail bloqueado ou Usuário sem Vínculo. A mesma resposta para todos, para não revelar se um e-mail
 * existe (enumeração de usuários, OWASP Authentication Cheat Sheet).
 */
public class InvalidCredentialsException extends ApiException {

    public InvalidCredentialsException() {
        super(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "E-mail ou senha incorretos.");
    }
}
