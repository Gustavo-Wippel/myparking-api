package com.myparking.api.platform.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Corpo do {@code POST /users} (RF-08): o Gestor cadastra um Operador ou concede Vínculo a um Consultor.
 * O Gestor de uma Empresa vem do Admin, pela plataforma (RN-09), e não por aqui.
 *
 * @param role {@code OPERATOR} ou {@code CONSULTANT}. Texto com {@code @Pattern}, e não o enum: um valor
 *             fora da lista vira um erro de validação no campo, e não um "JSON inválido".
 */
public record NewTeamMemberRequest(

        @NotBlank(message = "Nome é obrigatório")
        @Size(max = 100, message = "Nome deve ter no máximo {max} caracteres")
        String name,

        @NotBlank(message = "E-mail é obrigatório")
        @Email(message = "E-mail inválido")
        @Size(max = 254, message = "E-mail deve ter no máximo {max} caracteres")
        String email,

        @NotNull(message = "Perfil é obrigatório")
        @Pattern(regexp = "OPERATOR|CONSULTANT", message = "Perfil deve ser OPERATOR ou CONSULTANT")
        String role
) {
}
