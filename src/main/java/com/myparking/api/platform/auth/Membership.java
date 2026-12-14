package com.myparking.api.platform.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * O Vínculo (glossário): "o Usuário X pode entrar na Empresa Y". No autenticador, só a existência
 * (ADR 0013); o Perfil fica no banco da Empresa.
 *
 * <p>A chave é o par (Usuário, Empresa): um {@link EmbeddedId}, a forma do JPA para chave composta. O
 * {@code equals} e o {@code hashCode} da chave são obrigatórios: o Hibernate a usa como chave de mapa.
 */
@Entity
@Table(name = "membership")
public class Membership {

    @EmbeddedId
    private Key id;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /**
     * Se o Vínculo é de Consultor (V7): só o necessário para a RN-02 ("só o Consultor tem Vínculo com mais
     * de uma Empresa"), que é uma regra entre Empresas. O Perfil em si continua no banco da Empresa.
     */
    @Column(nullable = false)
    private boolean consultant;

    /** Exigido pelo JPA. Não use. */
    protected Membership() {
    }

    public Membership(UUID userId, UUID tenantId, boolean consultant, Instant now) {
        this.id = new Key(userId, tenantId);
        this.consultant = consultant;
        this.createdAt = now;
    }

    public boolean isConsultant() {
        return consultant;
    }

    /** Acompanha a mudança de Perfil (T5.2): gravada no autenticador antes do banco da Empresa (RN-19). */
    public void setConsultant(boolean consultant) {
        this.consultant = consultant;
    }

    public UUID userId() {
        return id.userId;
    }

    public UUID tenantId() {
        return id.tenantId;
    }

    @Embeddable
    public static class Key implements Serializable {

        @Column(name = "user_id", nullable = false)
        private UUID userId;

        @Column(name = "tenant_id", nullable = false)
        private UUID tenantId;

        protected Key() {
        }

        public Key(UUID userId, UUID tenantId) {
            this.userId = Objects.requireNonNull(userId);
            this.tenantId = Objects.requireNonNull(tenantId);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && userId.equals(key.userId) && tenantId.equals(key.tenantId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(userId, tenantId);
        }
    }
}
