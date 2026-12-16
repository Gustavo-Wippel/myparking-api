package com.myparking.api.platform.auth;

import com.myparking.api.shared.id.UuidV7;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Um link de Convite ou de redefinição de senha (RN-12): só o hash do token fica guardado. */
@Entity
@Table(name = "password_token")
public class PasswordToken {

    /** Para que serve o link, e quanto tempo ele vale. */
    public enum Purpose {
        /** Definir a primeira senha. */
        INVITE(Duration.ofHours(24)),
        /** Esqueci minha senha. */
        RESET(Duration.ofMinutes(30));

        private final Duration validity;

        Purpose(Duration validity) {
            this.validity = validity;
        }

        public Duration validity() {
            return validity;
        }
    }

    @Id
    private UUID id;

    @Column(name = "token_hash", nullable = false, updatable = false)
    private byte[] tokenHash;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 10)
    private Purpose purpose;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "used_at")
    private Instant usedAt;

    /** Exigido pelo JPA. Não use. */
    protected PasswordToken() {
    }

    PasswordToken(byte[] tokenHash, UUID userId, Purpose purpose, Instant now) {
        this.id = UuidV7.next();
        this.tokenHash = Objects.requireNonNull(tokenHash);
        this.userId = Objects.requireNonNull(userId);
        this.purpose = Objects.requireNonNull(purpose);
        this.createdAt = now;
        this.expiresAt = now.plus(purpose.validity());
    }

    /** Ainda serve: não foi usado nem invalidado, e não venceu. */
    public boolean isUsableAt(Instant now) {
        return usedAt == null && now.isBefore(expiresAt);
    }

    /** Usado, ou invalidado por um link mais novo: não serve mais. */
    public void markUsed(Instant now) {
        if (usedAt == null) {
            usedAt = now;
        }
    }

    public UUID getUserId() {
        return userId;
    }

    public Purpose getPurpose() {
        return purpose;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
