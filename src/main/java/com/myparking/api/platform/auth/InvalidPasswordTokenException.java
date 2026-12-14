package com.myparking.api.platform.auth;

import com.myparking.api.shared.error.ApiException;
import org.springframework.http.HttpStatus;

/**
 * O link não serve: não existe, já foi usado, foi trocado por um mais novo ou venceu. Uma recusa só para
 * todos os casos (RN-12): dizer "já foi usado" confirmaria a quem tem um link velho que ele foi real.
 */
public class InvalidPasswordTokenException extends ApiException {

    public InvalidPasswordTokenException() {
        super(HttpStatus.BAD_REQUEST, "INVALID_PASSWORD_LINK", "Este link é inválido ou venceu. Peça um novo.");
    }
}
