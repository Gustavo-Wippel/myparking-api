package com.myparking.api.platform.auth;

import com.myparking.api.shared.error.ApiException;
import org.springframework.http.HttpStatus;

/**
 * O cadastro foi feito, mas o e-mail do Convite não saiu (o servidor SMTP falhou). {@code 503}: quem
 * cadastrou precisa saber, para reenviar o Convite.
 */
public class InviteNotSentException extends ApiException {

    public InviteNotSentException(Throwable cause) {
        super(HttpStatus.SERVICE_UNAVAILABLE, "INVITE_NOT_SENT",
                "O Usuário foi cadastrado, mas o e-mail do Convite não pôde ser enviado. Reenvie o Convite.", cause);
    }
}
