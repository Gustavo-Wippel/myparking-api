package com.myparking.api.shared.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Optional;
import java.util.UUID;

/**
 * A Sessão da requisição atual, lida do {@code SecurityContext} (o JWT já validado pelo Spring Security).
 * Para as regras que dependem de QUEM pede e não cabem no {@code @PreAuthorize}, como o escopo do Operador
 * (RN-15).
 */
public final class CurrentSession {

    private CurrentSession() {
    }

    /**
     * O id do Usuário, se a requisição é de um Operador; vazio para os outros Perfis e para o que roda sem
     * requisição (a subida da API, por exemplo), que alcançam todas as Unidades.
     */
    public static Optional<UUID> operatorId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwt
                && jwt.getAuthorities().stream().anyMatch(a -> "ROLE_OPERATOR".equals(a.getAuthority()))) {
            return Optional.of(UUID.fromString(jwt.getToken().getSubject()));
        }
        return Optional.empty();
    }
}
