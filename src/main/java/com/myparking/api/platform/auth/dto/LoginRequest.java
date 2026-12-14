package com.myparking.api.platform.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Corpo do {@code POST /auth/login}. Só obrigatoriedade e um teto de tamanho: as regras de senha
 * (RN-13) valem na criação, não no login. O teto evita que alguém mande megabytes para o hash; ele fica
 * bem acima dos 64 caracteres permitidos (um caractere pode ocupar até 2 {@code char}).
 */
public record LoginRequest(

        @NotBlank(message = "E-mail é obrigatório")
        @Size(max = 254, message = "E-mail deve ter no máximo {max} caracteres")
        String email,

        @NotBlank(message = "Senha é obrigatória")
        @Size(max = 256, message = "Senha deve ter no máximo {max} caracteres")
        String password
) {

    /** Nunca imprime a senha (o {@code toString} padrão de um record imprimiria todos os campos). */
    @Override
    public String toString() {
        return "LoginRequest[email=***, password=***]";
    }
}
