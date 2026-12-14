package com.myparking.api.tenant.user;

import com.myparking.api.shared.error.ApiException;
import org.springframework.http.HttpStatus;

/**
 * {@code 404 USER_NOT_FOUND}: nenhum Usuário com o id pedido nesta Empresa. Um Usuário de outra Empresa
 * recebe a mesma resposta de um inexistente: o id de outra Empresa não existe aqui.
 */
public class UserNotFoundException extends ApiException {

    public UserNotFoundException() {
        super(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "Usuário não encontrado.");
    }
}
