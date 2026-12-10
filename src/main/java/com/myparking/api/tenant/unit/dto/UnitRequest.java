package com.myparking.api.tenant.unit.dto;

import com.myparking.api.shared.validation.BrazilianStates;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Corpo do cadastro e da edição de uma Unidade ({@code POST /units}, T2.1; {@code PUT /units/{id}},
 * T2.2). Na edição, todos os campos são obrigatórios: o {@code PUT} substitui a Unidade inteira.
 *
 * <p>Diferente do cadastro de Empresa (contrato estrito, sem "consertar" a entrada), aqui a API
 * normaliza o que é digitado por gente no balcão: espaços nas pontas saem e a UF vira maiúscula
 * (decisão 3 da T2.1). O slug e o CNPJ são identificadores; nome e endereço são texto livre.
 */
public record UnitRequest(

        @NotBlank(message = "Nome é obrigatório")
        @Size(max = 100, message = "Nome deve ter no máximo {max} caracteres")
        String name,

        @NotBlank(message = "Endereço é obrigatório")
        @Size(max = 200, message = "Endereço deve ter no máximo {max} caracteres")
        String address,

        @NotBlank(message = "Cidade é obrigatória")
        @Size(max = 100, message = "Cidade deve ter no máximo {max} caracteres")
        String city,

        // @NotNull (e não @NotBlank): vazio e espaços já são recusados pela regex, com uma só mensagem.
        @NotNull(message = "UF é obrigatória")
        @Pattern(regexp = BrazilianStates.REGEX, message = "UF deve ser uma das 27 siglas (ex.: SC)")
        String state
) {
}
