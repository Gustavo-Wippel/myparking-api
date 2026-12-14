package com.myparking.api.tenant.unit;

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
 * Uma Unidade atribuída a um Operador (RN-15, T5.4). Só a ligação: a chave composta (Operador, Unidade),
 * como o {@code Membership} do autenticador. Fica em {@code tenant.unit}, e não em {@code tenant.user},
 * porque responde "que Unidades esta pessoa alcança", uma pergunta das Unidades.
 */
@Entity
@Table(name = "operator_unit")
public class OperatorUnit {

    @EmbeddedId
    private Key id;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Exigido pelo JPA. Não use. */
    protected OperatorUnit() {
    }

    public OperatorUnit(UUID userId, long unitId, Instant now) {
        this.id = new Key(userId, unitId);
        this.createdAt = now;
    }

    public UUID userId() {
        return id.userId;
    }

    public long unitId() {
        return id.unitId;
    }

    @Embeddable
    public static class Key implements Serializable {

        @Column(name = "user_id", nullable = false)
        private UUID userId;

        @Column(name = "unit_id", nullable = false)
        private long unitId;

        protected Key() {
        }

        public Key(UUID userId, long unitId) {
            this.userId = Objects.requireNonNull(userId);
            this.unitId = unitId;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && userId.equals(key.userId) && unitId == key.unitId;
        }

        @Override
        public int hashCode() {
            return Objects.hash(userId, unitId);
        }
    }
}
