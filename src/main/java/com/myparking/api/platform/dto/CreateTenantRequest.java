package com.myparking.api.platform.dto;

import com.myparking.api.shared.validation.Cnpj;
import com.myparking.api.tenancy.TenantDatabaseNames;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Corpo do cadastro de uma Empresa ({@code POST /platform/tenants}, T2.5).
 *
 * <p>O contrato é estrito: a API valida e recusa (400), nunca "conserta" a entrada. O CNPJ chega
 * no formato canônico (sem pontuação, letras maiúsculas) e é gravado exatamente assim.
 */
public record CreateTenantRequest(

        @NotBlank(message = "Nome é obrigatório")
        @Size(max = 150, message = "Nome deve ter no máximo {max} caracteres")
        String name,

        // @NotNull (e não @NotBlank): vazio e espaços já são recusados pela regex, com uma só mensagem.
        @NotNull(message = "Slug é obrigatório")
        @Size(max = TenantDatabaseNames.MAX_SLUG_LENGTH, message = "Slug deve ter no máximo {max} caracteres")
        @Pattern(regexp = TenantDatabaseNames.SLUG_REGEX,
                message = "Slug deve ter só letras minúsculas sem acento e números, com hífens apenas entre eles (ex.: centro-sul)")
        String slug,

        // @NotNull (e não @NotBlank): vazio e espaços já são recusados pelo @Cnpj, com uma só mensagem.
        @NotNull(message = "CNPJ é obrigatório")
        @Cnpj
        String cnpj
) {
}
