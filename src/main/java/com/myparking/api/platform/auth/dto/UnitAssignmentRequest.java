package com.myparking.api.platform.auth.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Corpo do {@code PUT /users/{id}/units} (RN-15): as Unidades do Operador, o conjunto inteiro. Uma lista
 * vazia tira todas.
 */
public record UnitAssignmentRequest(

        @NotNull(message = "A lista de Unidades é obrigatória (vazia tira todas)")
        @Size(max = 500, message = "No máximo {max} Unidades")
        List<@NotNull(message = "Unidade inválida") Long> unitIds
) {
}
