package com.myparking.api.platform;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;
import java.util.UUID;

/**
 * Uma mudança de status de uma Empresa (RF-09, ADR 0006).
 *
 * <p>Faz parte do agregado {@link Tenant}: só ele cria instâncias desta classe (o construtor é
 * package-private), então toda mudança de status gera histórico. {@code @Immutable} diz ao
 * Hibernate que a linha nunca é alterada depois de inserida: ele nem procura mudanças nela.
 */
@Entity
@Immutable
@Table(name = "tenant_status_history")
public class TenantStatusHistory {

    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    /** LAZY: carregar uma linha do histórico não precisa trazer a Empresa junto. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tenant_id", nullable = false, updatable = false)
    private Tenant tenant;

    @Enumerated(EnumType.STRING)
    @Column(name = "previous_status", length = 20)
    private TenantStatus previousStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "new_status", nullable = false, length = 20)
    private TenantStatus newStatus;

    @Column(length = 500)
    private String reason;

    @CreationTimestamp
    @Column(name = "changed_at", nullable = false, updatable = false)
    private Instant changedAt;

    /** Quem pediu a mudança (RF-13 da análise 003); nulo quando foi a própria API. */
    @Column(name = "changed_by", updatable = false)
    private UUID changedBy;

    /** Exigido pelo JPA (o Hibernate instancia via reflexão ao ler do banco). Não use. */
    protected TenantStatusHistory() {
    }

    TenantStatusHistory(Tenant tenant, TenantStatus previousStatus, TenantStatus newStatus, String reason,
                        UUID changedBy) {
        this.changedBy = changedBy;
        this.tenant = tenant;
        this.previousStatus = previousStatus;
        this.newStatus = newStatus;
        this.reason = reason;
    }

    public UUID getId() {
        return id;
    }

    public TenantStatus getPreviousStatus() {
        return previousStatus;
    }

    public TenantStatus getNewStatus() {
        return newStatus;
    }

    public String getReason() {
        return reason;
    }

    public Instant getChangedAt() {
        return changedAt;
    }

    public UUID getChangedBy() {
        return changedBy;
    }
}
