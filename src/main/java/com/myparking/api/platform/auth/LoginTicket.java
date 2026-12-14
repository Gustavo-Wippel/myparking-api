package com.myparking.api.platform.auth;

import com.myparking.api.shared.id.UuidV7;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * O tíquete de login (RN-06): o comprovante de que a senha já foi conferida, entre o primeiro passo do
 * login e a escolha da Empresa. Só o hash fica guardado, como nos links de senha.
 */
@Entity
@Table(name = "login_ticket")
public class LoginTicket {

    /** 2 minutos (D33): tempo para escolher na lista, curto para um tíquete vazado valer pouco. */
    public static final Duration VALIDITY = Duration.ofMinutes(2);

    @Id
    private UUID id;

    @Column(name = "ticket_hash", nullable = false, updatable = false)
    private byte[] ticketHash;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "used_at")
    private Instant usedAt;

    /** Exigido pelo JPA. Não use. */
    protected LoginTicket() {
    }

    LoginTicket(byte[] ticketHash, UUID userId, Instant now) {
        this.id = UuidV7.next();
        this.ticketHash = Objects.requireNonNull(ticketHash);
        this.userId = Objects.requireNonNull(userId);
        this.createdAt = now;
        this.expiresAt = now.plus(VALIDITY);
    }

    /** Ainda serve: não foi usado e não venceu. */
    public boolean isUsableAt(Instant now) {
        return usedAt == null && now.isBefore(expiresAt);
    }

    public void markUsed(Instant now) {
        if (usedAt == null) {
            usedAt = now;
        }
    }

    public UUID getUserId() {
        return userId;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
