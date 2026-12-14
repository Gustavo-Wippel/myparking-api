package com.myparking.api.platform.auth;

import com.myparking.api.platform.auth.Session.RevokeReason;
import com.myparking.api.shared.security.SessionChecker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

/**
 * As Sessões depois do login: conferir (a cada requisição) e encerrar (ADR 0011).
 *
 * <p>{@link #isActive} vai ao banco em toda requisição autenticada: uma consulta pela chave primária.
 * É o preço da revogação imediata, escolhida pelo Gustavo (D4); um cache (ou o Redis) ficou registrado
 * como melhoria futura.
 */
@Service
@Transactional(transactionManager = "authTransactionManager")
public class SessionService implements SessionChecker {

    private static final Logger log = LoggerFactory.getLogger(SessionService.class);

    private final SessionRepository sessions;
    private final Clock clock;

    public SessionService(SessionRepository sessions, Clock clock) {
        this.sessions = sessions;
        this.clock = clock;
    }

    @Override
    @Transactional(transactionManager = "authTransactionManager", readOnly = true)
    public boolean isActive(UUID sessionId, UUID userId) {
        return sessions.findById(sessionId)
                .filter(session -> session.getUserId().equals(userId))
                .filter(session -> session.isActiveAt(clock.instant()))
                .isPresent();
    }

    /**
     * Encerra todas as Sessões do Usuário, menos uma (a da troca de senha, RN-08); {@code null} para
     * encerrar todas (a redefinição pelo link).
     */
    public void endAllOf(UUID userId, RevokeReason reason, UUID except) {
        sessions.findByUserIdAndRevokedAtIsNull(userId).stream()
                .filter(session -> !session.getId().equals(except))
                .forEach(session -> session.revoke(reason, clock.instant()));
    }

    /**
     * Encerra as Sessões do Usuário numa Empresa (mudar Perfil e revogar, RN-08): o próximo pedido de cada uma
     * já recebe {@code 401}. {@code WARN}, porque é uma ação contra a vontade de quem estava logado.
     */
    public void endAllIn(UUID userId, UUID tenantId, RevokeReason reason) {
        List<Session> open = sessions.findByUserIdAndTenantIdAndRevokedAtIsNull(userId, tenantId);
        open.forEach(session -> session.revoke(reason, clock.instant()));
        if (!open.isEmpty()) {
            log.warn("{} Sessão(ões) do Usuário {} na Empresa {} encerrada(s): {}", open.size(), userId, tenantId,
                    reason);
        }
    }

    /** Encerra uma Sessão (logout). Encerrar de novo não muda nada. */
    public void end(UUID sessionId, RevokeReason reason) {
        sessions.findById(sessionId).ifPresent(session -> {
            session.revoke(reason, clock.instant());
            log.info("Sessão {} encerrada: {}", sessionId, reason);
        });
    }
}
