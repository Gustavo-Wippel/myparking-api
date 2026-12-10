package com.myparking.api.tenant.stay;

import com.myparking.api.shared.error.ApiException;
import org.springframework.http.HttpStatus;

/** {@code 404 STAY_NOT_FOUND}: nenhuma Estadia com o id pedido no banco desta Empresa. */
public class StayNotFoundException extends ApiException {

    public StayNotFoundException() {
        super(HttpStatus.NOT_FOUND, "STAY_NOT_FOUND", "Estadia não encontrada.");
    }
}
