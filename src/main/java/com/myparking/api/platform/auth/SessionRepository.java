package com.myparking.api.platform.auth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

/** As Sessões no autenticador. */
public interface SessionRepository extends JpaRepository<Session, UUID> {

    /** As Sessões ainda não encerradas (as vencidas também; encerrá-las não muda nada). */
    List<Session> findByUserIdAndRevokedAtIsNull(UUID userId);

    /** As Sessões ainda não encerradas do Usuário numa Empresa (mudar Perfil e revogar, RN-08). */
    List<Session> findByUserIdAndTenantIdAndRevokedAtIsNull(UUID userId, UUID tenantId);
}
