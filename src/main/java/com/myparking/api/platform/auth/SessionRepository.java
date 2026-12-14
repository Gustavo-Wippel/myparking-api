package com.myparking.api.platform.auth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/** As Sessões no autenticador. */
public interface SessionRepository extends JpaRepository<Session, UUID> {
}
