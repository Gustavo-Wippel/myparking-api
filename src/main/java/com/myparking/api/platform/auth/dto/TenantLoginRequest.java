package com.myparking.api.platform.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Corpo do {@code POST /auth/login/tenant}, o segundo passo do login (RN-06).
 *
 * @param ticket o tíquete devolvido pelo primeiro passo
 * @param tenant o slug da Empresa escolhida; nulo para a "Plataforma" (só o Admin)
 */
public record TenantLoginRequest(

        @NotBlank(message = "Tíquete é obrigatório")
        @Size(max = 64, message = "Tíquete deve ter no máximo {max} caracteres")
        String ticket,

        @Size(max = 63, message = "Empresa deve ter no máximo {max} caracteres")
        String tenant
) {

    /** Nunca imprime o tíquete. */
    @Override
    public String toString() {
        return "TenantLoginRequest[ticket=***, tenant=" + tenant + "]";
    }
}
