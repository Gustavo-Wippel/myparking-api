package com.myparking.api.platform.auth;

import com.myparking.api.shared.error.ApiException;
import org.springframework.http.HttpStatus;

/**
 * {@code 401 INVALID_LOGIN_TICKET}: o tíquete do segundo passo não existe, venceu ou já foi usado. A
 * mesma resposta nos três casos. {@code 401}, e não {@code 400}: a saída é entrar de novo com a senha, e
 * o front já leva o {@code 401} ao login (D26).
 */
public class InvalidLoginTicketException extends ApiException {

    public InvalidLoginTicketException() {
        super(HttpStatus.UNAUTHORIZED, "INVALID_LOGIN_TICKET",
                "O tempo para escolher a Empresa acabou. Entre de novo.");
    }
}
