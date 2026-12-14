package com.myparking.api.platform.auth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

/** As Sessões no autenticador. */
public interface SessionRepository extends JpaRepository<Session, UUID> {

    /** As Sessões ainda não encerradas (as vencidas também; encerrá-las não muda nada). */
    List<Session> findByUserIdAndRevokedAtIsNull(UUID userId);
}
