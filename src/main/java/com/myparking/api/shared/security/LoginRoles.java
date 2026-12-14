package com.myparking.api.shared.security;

/**
 * Os valores da claim {@code role} do JWT (glossário: Perfil e Admin da plataforma). No Spring Security,
 * cada um vira a autoridade {@code ROLE_<valor>}: {@code hasRole("MANAGER")} confere {@code ROLE_MANAGER}.
 */
public final class LoginRoles {

    /** O Admin da plataforma, na Sessão "Plataforma" (ADR 0014). */
    public static final String PLATFORM_ADMIN = "PLATFORM_ADMIN";

    private LoginRoles() {
    }
}
