package com.myparking.api.tenant.pricing.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/**
 * Corpo de {@code PUT /units/{id}/price-table} (RF-04): a Tabela inteira, carro e moto. O
 * {@code @Valid} faz a validação descer para dentro de cada um; sem ele, só o {@code @NotNull} seria
 * conferido, e um valor de 3 casas passaria até o domínio (e viraria {@code 500}).
 */
public record PriceTableRequest(

        @NotNull(message = "Valores do carro são obrigatórios")
        @Valid
        PriceRatesRequest car,

        @NotNull(message = "Valores da moto são obrigatórios")
        @Valid
        PriceRatesRequest motorcycle
) {
}
