package com.myparking.api.tenant.pricing;

import com.myparking.api.shared.error.ApiException;
import org.springframework.http.HttpStatus;

/** {@code 404 PRICE_TABLE_NOT_FOUND}: a Unidade existe, mas ainda não tem Tabela de preços. */
public class PriceTableNotFoundException extends ApiException {

    public PriceTableNotFoundException() {
        super(HttpStatus.NOT_FOUND, "PRICE_TABLE_NOT_FOUND", "A Unidade ainda não tem Tabela de preços.");
    }
}
