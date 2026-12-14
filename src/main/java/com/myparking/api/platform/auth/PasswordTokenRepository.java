package com.myparking.api.platform.auth;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PasswordTokenRepository extends JpaRepository<PasswordToken, UUID> {

    Optional<PasswordToken> findByTokenHash(byte[] tokenHash);

    /**
     * O mesmo, com a linha travada até o fim da transação ({@code SELECT ... FOR UPDATE}): dois usos
     * simultâneos do mesmo link esperam um pelo outro, e o segundo já o vê usado.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<PasswordToken> findLockedByTokenHash(byte[] tokenHash);

    List<PasswordToken> findByUserIdAndUsedAtIsNull(UUID userId);

    List<PasswordToken> findByUserIdAndPurposeAndUsedAtIsNull(UUID userId, PasswordToken.Purpose purpose);
}
