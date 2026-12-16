package com.myparking.api.tenant.unit;

import com.myparking.api.shared.error.ConflictException;
import com.myparking.api.vehicle.VehicleType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.util.Objects;

/**
 * A Capacidade e a Ocupação de uma Unidade para um tipo de veículo (GLOSSARY; ADR 0023): uma linha por
 * (Unidade, tipo). As regras ficam aqui, no domínio (D19), e não no banco: o banco só guarda e trava.
 *
 * <p><b>Quem chama precisa ter TRAVADO a linha</b> ({@code UnitCapacityRepository.findForUpdate}). Sem a
 * trava, dois Check-ins leem a mesma Ocupação, os dois passam na regra e a Unidade passa da Capacidade
 * (a corrida "conta, depois grava", ADR 0010).
 */
@Entity
@Table(name = "unit_capacity")
public class UnitCapacity {

    static final String CODE_UNIT_FULL = "UNIT_FULL";
    static final String CODE_BELOW_OCCUPANCY = "CAPACITY_BELOW_OCCUPANCY";
    public static final int MAX_CAPACITY = 9999;

    @EmbeddedId
    private Key id;

    @Column(nullable = false)
    private int capacity;

    @Column(nullable = false)
    private int occupancy;

    /** Exigido pelo JPA. Não use. */
    protected UnitCapacity() {
    }

    /** Uma Unidade nova: a Capacidade do cadastro e nenhuma Vaga ocupada. */
    public UnitCapacity(long unitId, VehicleType type, int capacity) {
        this.id = new Key(unitId, type);
        this.capacity = requireValid(capacity);
    }

    /**
     * Um Check-in (RN-02, RN-03): ocupa uma Vaga. Com a Unidade lotada, recusa com {@code UNIT_FULL},
     * a não ser que a Política de lotação permita passar da Capacidade.
     */
    public void occupy(boolean overCapacityAllowed) {
        if (isFull() && !overCapacityAllowed) {
            throw new ConflictException(CODE_UNIT_FULL,
                    "A Unidade está lotada para " + plural(id.vehicleType) + ": "
                            + occupancy + " de " + capacity + " Vagas ocupadas.");
        }
        occupancy++;
    }

    /**
     * Um Checkout (RN-04): libera uma Vaga. Nunca abaixo de zero: o {@code CHECK} do banco recusaria, e
     * uma Ocupação zero com uma Estadia em aberto só acontece com dado gravado por fora da API.
     */
    public void release() {
        if (occupancy > 0) {
            occupancy--;
        }
    }

    /**
     * O Gestor muda a Capacidade (RN-01, RN-05). O mesmo valor passa sem validar nada (a edição manda a
     * Unidade inteira); um valor novo abaixo da Ocupação é recusado: as Vagas a menos têm carro parado.
     */
    public void changeCapacity(int newCapacity) {
        if (newCapacity == capacity) {
            return;
        }
        requireValid(newCapacity);
        if (newCapacity < occupancy) {
            throw new ConflictException(CODE_BELOW_OCCUPANCY,
                    "A Capacidade para " + plural(id.vehicleType) + " não pode ser " + newCapacity
                            + ": há " + occupancy + " Vagas ocupadas.");
        }
        capacity = newCapacity;
    }

    /** Lotada: nenhuma Vaga livre. Com a Política "permitir", a Ocupação pode passar da Capacidade. */
    public boolean isFull() {
        return occupancy >= capacity;
    }

    /** As Vagas livres, nunca negativas (RN-06): 43 carros numa Capacidade de 40 dão 0. */
    public int available() {
        return Math.max(0, capacity - occupancy);
    }

    public long unitId() {
        return id.unitId;
    }

    public VehicleType vehicleType() {
        return id.vehicleType;
    }

    public int capacity() {
        return capacity;
    }

    public int occupancy() {
        return occupancy;
    }

    private static int requireValid(int capacity) {
        if (capacity < 0 || capacity > MAX_CAPACITY) {
            // O DTO já recusa com 400: chegar aqui é erro de programação.
            throw new IllegalArgumentException("Capacidade fora de 0 a " + MAX_CAPACITY + ": " + capacity);
        }
        return capacity;
    }

    private static String plural(VehicleType type) {
        return type == VehicleType.CAR ? "carros" : "motos";
    }

    @Embeddable
    public static class Key implements Serializable {

        @Column(name = "unit_id", nullable = false)
        private long unitId;

        @Enumerated(EnumType.STRING)
        @Column(name = "vehicle_type", nullable = false, length = 10)
        private VehicleType vehicleType;

        protected Key() {
        }

        public Key(long unitId, VehicleType vehicleType) {
            this.unitId = unitId;
            this.vehicleType = Objects.requireNonNull(vehicleType);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && unitId == key.unitId && vehicleType == key.vehicleType;
        }

        @Override
        public int hashCode() {
            return Objects.hash(unitId, vehicleType);
        }
    }
}
