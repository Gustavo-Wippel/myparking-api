package com.myparking.api.tenant.unit;

import com.myparking.api.shared.error.ApiException;
import org.springframework.http.HttpStatus;

/** {@code 404 UNIT_NOT_FOUND}: nenhuma Unidade com o id pedido no banco desta Empresa. */
public class UnitNotFoundException extends ApiException {

    public UnitNotFoundException() {
        super(HttpStatus.NOT_FOUND, "UNIT_NOT_FOUND", "Unidade não encontrada.");
    }
}
