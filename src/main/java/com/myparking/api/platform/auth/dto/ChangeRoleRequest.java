package com.myparking.api.platform.auth.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * Corpo do {@code PUT /users/{id}/role} (RN-10). {@code MANAGER} só o Admin concede (RN-09); a regra é
 * conferida no {@code TeamService}, porque depende de quem pede.
 */
public record ChangeRoleRequest(

        @NotNull(message = "Perfil é obrigatório")
        @Pattern(regexp = "MANAGER|OPERATOR|CONSULTANT", message = "Perfil deve ser MANAGER, OPERATOR ou CONSULTANT")
        String role
) {
}
