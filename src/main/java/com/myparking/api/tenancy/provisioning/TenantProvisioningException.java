package com.myparking.api.tenancy.provisioning;

/**
 * Falha ao criar a estrutura de banco de uma Empresa. A mensagem nunca contém senha: no máximo,
 * os nomes do banco e do login, que não são segredo.
 */
public class TenantProvisioningException extends RuntimeException {

    public TenantProvisioningException(String message) {
        super(message);
    }

    public TenantProvisioningException(String message, Throwable cause) {
        super(message, cause);
    }
}
