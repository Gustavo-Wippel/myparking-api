package com.myparking.api.platform.dto;

import com.myparking.api.tenant.user.TenantUser;

import java.util.UUID;

/**
 * O Usuário cadastrado na Empresa.
 *
 * @param invited se um Convite foi enviado; {@code false} para o Consultor que já existia e só ganhou o
 *                Vínculo (RN-11): ele entra com a senha que já tem
 */
public record RegisteredUserResponse(UUID id, String name, String email, String role, boolean invited) {

    public static RegisteredUserResponse of(TenantUser user, boolean invited) {
        return new RegisteredUserResponse(user.getId(), user.getName(), user.getEmail(), user.getRole().name(),
                invited);
    }
}
