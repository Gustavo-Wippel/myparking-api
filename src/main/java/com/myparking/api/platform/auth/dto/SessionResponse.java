package com.myparking.api.platform.auth.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

/**
 * Quem está na Sessão: a resposta do login e do {@code GET /auth/me}. O token não aparece aqui: ele só
 * existe no cookie {@code HttpOnly}, fora do alcance do JavaScript.
 *
 * <p>Os nomes ({@code name} e {@code tenantName}) são lidos no banco a cada resposta, e não guardados no JWT
 * (T4.1 do plano 003): um nome trocado apareceria velho até o token vencer (plano 004, T1.1).
 *
 * @param name       como a pessoa aparece na barra de cima: o nome do cadastro na Empresa, ou
 *                   "Admin da plataforma" na Sessão "Plataforma" (o Usuário do autenticador não tem nome)
 * @param role       o Perfil na Empresa, ou {@code PLATFORM_ADMIN} na Sessão "Plataforma"
 * @param platformAdmin se é o Admin da plataforma (ADR 0014). Numa Empresa, o {@code role} dele é o do
 *                   cadastro dele lá ({@code MANAGER}); a barra de cima usa este campo para mostrar "Admin" (plano 004, T4.1)
 * @param tenant     o slug da Empresa; ausente na Sessão "Plataforma"
 * @param tenantName o nome da Empresa; ausente na Sessão "Plataforma"
 * @param expiresAt  quando a Sessão vence (o front pode avisar antes)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SessionResponse(UUID userId, String email, String name, String role, boolean platformAdmin,
                              String tenant, String tenantName, Instant expiresAt) {
}
