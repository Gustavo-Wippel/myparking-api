package com.myparking.api.platform.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Trocar a senha, já logado (RF-04): a atual e a nova. */
public record ChangePasswordRequest(
        @NotBlank(message = "Senha atual é obrigatória")
        @Size(max = 256, message = "Senha atual deve ter no máximo {max} caracteres")
        String currentPassword,

        @NotBlank(message = "Senha nova é obrigatória")
        @Size(max = 256, message = "Senha nova deve ter no máximo {max} caracteres")
        String newPassword) {

    @Override
    public String toString() {
        return "ChangePasswordRequest[currentPassword=***, newPassword=***]";
    }
}
