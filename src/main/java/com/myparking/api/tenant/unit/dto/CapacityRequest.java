package com.myparking.api.tenant.unit.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * As Vagas da Unidade por tipo de veículo (análise 005, RF-06). {@code Integer} (e não {@code int}): sem o
 * campo no JSON, o Jackson deixaria um {@code int} em 0, e a Unidade nasceria sem Vagas em silêncio. Com
 * {@code Integer}, o campo ausente vira nulo e o {@code @NotNull} responde 400.
 */
public record CapacityRequest(

        @NotNull(message = "Capacidade de carros é obrigatória")
        @Min(value = 0, message = "Capacidade de carros não pode ser negativa")
        @Max(value = 9999, message = "Capacidade de carros deve ser no máximo {value}")
        Integer car,

        @NotNull(message = "Capacidade de motos é obrigatória")
        @Min(value = 0, message = "Capacidade de motos não pode ser negativa")
        @Max(value = 9999, message = "Capacidade de motos deve ser no máximo {value}")
        Integer motorcycle
) {
}
