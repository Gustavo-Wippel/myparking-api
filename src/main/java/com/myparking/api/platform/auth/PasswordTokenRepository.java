package com.myparking.api.platform.auth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PasswordTokenRepository extends JpaRepository<PasswordToken, UUID> {

    Optional<PasswordToken> findByTokenHash(byte[] tokenHash);

    List<PasswordToken> findByUserIdAndPurposeAndUsedAtIsNull(UUID userId, PasswordToken.Purpose purpose);
}
