package com.myparking.api.platform.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** O link usado (RF-06): o token do link e a senha nova, numa chamada só (RN-12). */
public record PasswordResetConfirmRequest(
        @NotBlank(message = "Token é obrigatório")
        @Size(max = 100, message = "Token deve ter no máximo {max} caracteres")
        String token,

        @NotBlank(message = "Senha é obrigatória")
        @Size(max = 256, message = "Senha deve ter no máximo {max} caracteres")
        String password) {

    /** Nem o token nem a senha vão para um log. */
    @Override
    public String toString() {
        return "PasswordResetConfirmRequest[token=***, password=***]";
    }
}
