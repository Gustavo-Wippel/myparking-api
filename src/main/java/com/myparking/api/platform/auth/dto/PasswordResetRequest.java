package com.myparking.api.platform.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** "Esqueci minha senha" (RF-05): só o e-mail. */
public record PasswordResetRequest(
        @NotBlank(message = "E-mail é obrigatório")
        @Email(message = "E-mail inválido")
        @Size(max = 254, message = "E-mail deve ter no máximo {max} caracteres")
        String email) {

    @Override
    public String toString() {
        return "PasswordResetRequest[email=***]";
    }
}
