package com.myparking.api.shared.security;

import java.util.UUID;

/**
 * "Esta Sessão ainda vale?" (ADR 0011). A interface fica aqui, na segurança, e a implementação no
 * pacote que conhece o banco ({@code platform.auth}): a validação do token depende de uma abstração, e
 * não do repositório (inversão de dependência). Assim o pacote {@code shared} não conhece o {@code platform}.
 */
public interface SessionChecker {

    /** Verdadeiro se a Sessão existe, é do Usuário, não foi encerrada e não venceu. */
    boolean isActive(UUID sessionId, UUID userId);
}
