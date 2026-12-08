package com.myparking.api.tenancy.crypto;

/**
 * Falha ao criptografar ou descriptografar uma senha de banco de Empresa.
 *
 * <p>É uma exceção inesperada (não é erro do cliente): se chegar a um controller, vira 500 com
 * stack trace no log. Quem a trata de forma específica é o roteamento (T3.3), que deixa a
 * Empresa indisponível (503). As mensagens nunca incluem a senha nem a chave.
 */
public class CredentialCipherException extends RuntimeException {

    public CredentialCipherException(String message, Throwable cause) {
        super(message, cause);
    }
}
