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
        return token().filter(jwt -> jwt.getAuthorities().stream()
                        .anyMatch(authority -> "ROLE_OPERATOR".equals(authority.getAuthority())))
                .map(jwt -> UUID.fromString(jwt.getToken().getSubject()));
    }

    /** O id do Usuário da Sessão, de qualquer Perfil: quem fez o Check-in e o Checkout (RN-17). */
    public static Optional<UUID> userId() {
        return token().map(jwt -> UUID.fromString(jwt.getToken().getSubject()));
    }

    private static Optional<JwtAuthenticationToken> token() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication instanceof JwtAuthenticationToken jwt ? Optional.of(jwt) : Optional.empty();
    }
}
