package com.myparking.api.platform;

import com.myparking.api.shared.error.ApiException;
import org.springframework.http.HttpStatus;

/** {@code 404 TENANT_NOT_FOUND}: nenhuma Empresa com o id pedido (endpoints da plataforma). */
public class TenantNotFoundException extends ApiException {

    public TenantNotFoundException() {
        super(HttpStatus.NOT_FOUND, "TENANT_NOT_FOUND", "Empresa não encontrada.");
    }
}
