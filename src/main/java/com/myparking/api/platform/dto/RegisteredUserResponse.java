package com.myparking.api.platform.dto;

import com.myparking.api.tenant.user.TenantUser;

import java.util.UUID;

/** O Usuário cadastrado na Empresa, à espera do Convite ser aceito. */
public record RegisteredUserResponse(UUID id, String name, String email, String role) {

    public static RegisteredUserResponse of(TenantUser user) {
        return new RegisteredUserResponse(user.getId(), user.getName(), user.getEmail(), user.getRole().name());
    }
}
