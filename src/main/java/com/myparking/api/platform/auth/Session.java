package com.myparking.api.platform.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.UuidGenerator;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A Sessão (glossário: "Sessão"; ADR 0011): do login até o logout, a revogação ou o vencimento.
 *
 * <p>O JWT carrega o id dela (claim {@code sid}). O token sozinho valeria até o {@code exp}, sem volta;
 * com a Sessão no banco, cada requisição confere se ela ainda vale, e encerrar a linha derruba o token
 * na requisição seguinte. É a "lista da portaria": o crachá (JWT) prova quem você é, mas o porteiro
 * ainda confere se o seu nome está na lista.
 *
 * <p>{@code userId} e {@code tenantId} são ids simples, sem {@code @ManyToOne}: a Sessão é lida em toda
 * requisição, e nunca precisa do Usuário inteiro. As chaves estrangeiras ficam no banco.
 */
@Entity
@Table(name = "user_session")
public class Session {

    /** 4 horas depois do login (D12): o {@code exp} do JWT é o mesmo instante. */
    public static final Duration DURATION = Duration.ofHours(4);

    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    /** Nula na Sessão "Plataforma" do Admin. */
    @Column(name = "tenant_id", updatable = false)
    private UUID tenantId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "revoke_reason", length = 30)
    private RevokeReason revokeReason;

    /** Exigido pelo JPA. Não use. */
    protected Session() {
    }

    private Session(UUID userId, UUID tenantId, Instant now) {
        this.userId = Objects.requireNonNull(userId);
        this.tenantId = tenantId;
        this.createdAt = now;
        this.expiresAt = now.plus(DURATION);
    }

    /** A Sessão "Plataforma" do Admin, sem Empresa. */
    public static Session platform(UUID adminId, Instant now) {
        return new Session(adminId, null, now);
    }

    /** Uma Sessão numa Empresa. */
    public static Session inTenant(UUID userId, UUID tenantId, Instant now) {
        return new Session(userId, Objects.requireNonNull(tenantId), now);
    }

    /** Vale se não foi encerrada e não venceu. */
    public boolean isActiveAt(Instant now) {
        return revokedAt == null && now.isBefore(expiresAt);
    }

    /** Encerra a Sessão; encerrar de novo não muda nada (o primeiro motivo fica). */
    public void revoke(RevokeReason reason, Instant now) {
        if (revokedAt == null) {
            this.revokedAt = now;
            this.revokeReason = Objects.requireNonNull(reason);
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public Optional<UUID> getTenantId() {
        return Optional.ofNullable(tenantId);
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Optional<RevokeReason> getRevokeReason() {
        return Optional.ofNullable(revokeReason);
    }

    /** Por que a Sessão foi encerrada (coluna {@code revoke_reason}). */
    public enum RevokeReason {
        LOGOUT,
        NEW_LOGIN,
        PASSWORD_CHANGED,
        PASSWORD_RESET,
        ROLE_CHANGED,
        MEMBERSHIP_REVOKED
    }
}
