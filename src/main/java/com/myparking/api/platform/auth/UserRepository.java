package com.myparking.api.platform.auth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

/** Os Usuários no autenticador. Os e-mails chegam aqui já normalizados ({@link User#normalizeEmail}). */
public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmail(String normalizedEmail);

    boolean existsByEmail(String normalizedEmail);

    /** "Existe algum Admin?" (RN-18): usa o índice parcial {@code ix_app_user_platform_admin}. */
    boolean existsByPlatformAdminTrue();
}
