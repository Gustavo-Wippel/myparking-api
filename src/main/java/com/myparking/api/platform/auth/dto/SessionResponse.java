package com.myparking.api.platform.auth.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

/**
 * Quem está na Sessão: a resposta do login e do {@code GET /auth/me}. O token não aparece aqui: ele só
 * existe no cookie {@code HttpOnly}, fora do alcance do JavaScript.
 *
 * @param role      o Perfil na Empresa, ou {@code PLATFORM_ADMIN} na Sessão "Plataforma"
 * @param tenant    o slug da Empresa; ausente na Sessão "Plataforma"
 * @param expiresAt quando a Sessão vence (o front pode avisar antes)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SessionResponse(UUID userId, String email, String role, String tenant, Instant expiresAt) {
}
