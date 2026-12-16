package com.myparking.api.tenant.unit;

import com.myparking.api.vehicle.VehicleType;

/**
 * Uma linha da consulta de Vagas (plano 005, T3.4): a Unidade e UM tipo de veículo. Uma projeção direto
 * para um record ({@code select new ...}): o Hibernate não carrega entidades, não as guarda no contexto de
 * persistência e não confere mudanças nelas no fim da transação. Só os valores que a resposta usa.
 */
public record UnitOccupancyRow(long unitId, String name, String address, boolean overCapacityAllowed,
                               VehicleType vehicleType, int capacity, int occupancy) {
}
