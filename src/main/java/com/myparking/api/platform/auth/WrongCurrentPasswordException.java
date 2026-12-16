package com.myparking.api.platform.auth;

import com.myparking.api.shared.error.ApiException;
import org.springframework.http.HttpStatus;

/**
 * A senha atual não confere na troca de senha (RF-04). {@code 400}, e não {@code 401}: a Sessão continua
 * válida, e um {@code 401} faria o front achar que ela acabou.
 */
public class WrongCurrentPasswordException extends ApiException {

    public WrongCurrentPasswordException() {
        super(HttpStatus.BAD_REQUEST, "WRONG_CURRENT_PASSWORD", "A senha atual está incorreta.");
    }
}
