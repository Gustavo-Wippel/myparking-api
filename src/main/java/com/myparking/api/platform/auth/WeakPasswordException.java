package com.myparking.api.platform.auth;

import com.myparking.api.shared.error.ApiException;
import com.myparking.api.shared.error.GlobalExceptionHandler;
import com.myparking.api.shared.error.GlobalExceptionHandler.FieldViolation;
import org.springframework.http.HttpStatus;

import java.util.List;

/**
 * A senha não atende à RN-13: 400 {@code VALIDATION_ERROR}, no mesmo formato da validação dos campos
 * ({@code errors}, uma entrada por regra quebrada), para o front mostrar tudo de uma vez.
 */
public class WeakPasswordException extends ApiException {

    public WeakPasswordException(String field, List<String> problems) {
        super(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "A requisição tem campos inválidos.");
        getBody().setProperty(GlobalExceptionHandler.ERRORS,
                problems.stream().map(problem -> new FieldViolation(field, problem)).toList());
    }
}
