package com.myparking.api.tenant.unit;

import com.myparking.api.vehicle.VehicleType;

import java.util.Collection;

/**
 * Uma Unidade com a sua Capacidade configurada por tipo: o que o cadastro, a edição e as consultas de
 * Unidade devolvem (plano 005, T3.2). Só a configuração: a Ocupação, que muda a cada Check-in, fica no
 * endpoint de Vagas (D20).
 */
public record UnitWithCapacity(Unit unit, int carCapacity, int motorcycleCapacity) {

    /** Monta a partir das linhas de {@code unit_capacity} desta Unidade; as duas precisam existir. */
    static UnitWithCapacity of(Unit unit, Collection<UnitCapacity> rows) {
        return new UnitWithCapacity(unit, capacityOf(unit, rows, VehicleType.CAR),
                capacityOf(unit, rows, VehicleType.MOTORCYCLE));
    }

    private static int capacityOf(Unit unit, Collection<UnitCapacity> rows, VehicleType type) {
        return rows.stream()
                .filter(row -> row.unitId() == unit.getId() && row.vehicleType() == type)
                .findFirst()
                .map(UnitCapacity::capacity)
                // Faltar é bug: o cadastro cria as duas linhas, e a V10 criou as das Unidades antigas.
                .orElseThrow(() -> new IllegalStateException(
                        "A Unidade " + unit.getId() + " não tem a linha de Capacidade de " + type));
    }
}
