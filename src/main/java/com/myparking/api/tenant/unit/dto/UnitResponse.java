package com.myparking.api.tenant.unit.dto;

import com.myparking.api.tenant.unit.Unit;
import com.myparking.api.tenant.unit.UnitWithCapacity;

import java.time.Instant;

/**
 * Uma Unidade nas respostas da API: a entidade nunca sai direto pelo JSON. Com a configuração de lotação
 * (plano 005, T3.2): a Capacidade por tipo e a Política. A Ocupação fica no endpoint de Vagas.
 */
public record UnitResponse(Long id, String name, String address, String city, String state,
                           Capacity capacity, boolean overCapacityAllowed,
                           Instant createdAt, Instant updatedAt) {

    public record Capacity(int car, int motorcycle) {
    }

    public static UnitResponse from(UnitWithCapacity details) {
        Unit unit = details.unit();
        return new UnitResponse(unit.getId(), unit.getName(), unit.getAddress(), unit.getCity(),
                unit.getState(), new Capacity(details.carCapacity(), details.motorcycleCapacity()),
                unit.isOverCapacityAllowed(), unit.getCreatedAt(), unit.getUpdatedAt());
    }
}
