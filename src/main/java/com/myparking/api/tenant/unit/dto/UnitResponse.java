package com.myparking.api.tenant.unit.dto;

import com.myparking.api.tenant.unit.Unit;

import java.time.Instant;

/** Uma Unidade nas respostas da API: a entidade nunca sai direto pelo JSON. */
public record UnitResponse(Long id, String name, String address, String city, String state,
                           Instant createdAt, Instant updatedAt) {

    public static UnitResponse from(Unit unit) {
        return new UnitResponse(unit.getId(), unit.getName(), unit.getAddress(), unit.getCity(),
                unit.getState(), unit.getCreatedAt(), unit.getUpdatedAt());
    }
}
