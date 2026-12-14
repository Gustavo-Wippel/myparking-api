package com.myparking.api.tenant.stay.dto;

import com.myparking.api.tenant.stay.Stay;
import com.myparking.api.vehicle.VehicleType;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Uma Estadia. {@code checkOutAt} e {@code amount} ficam nulos enquanto ela está em aberto.
 *
 * <p>Os ids da Unidade e da versão da Tabela saem dos proxies LAZY sem SELECT: o Hibernate já os
 * conhece pelas colunas {@code unit_id} e {@code price_table_version_id}.
 */
public record StayResponse(long id, long unitId, long priceTableVersionId, String licensePlate, String brand,
                           String model, VehicleType vehicleType, Instant checkInAt, Instant checkOutAt,
                           BigDecimal amount) {

    public static StayResponse from(Stay stay) {
        return new StayResponse(stay.getId(), stay.getUnit().getId(), stay.getPriceTableVersion().getId(),
                stay.getLicensePlate().value(), stay.getBrand(), stay.getModel(), stay.getVehicleType(),
                stay.getCheckInAt(), stay.getCheckOutAt(), stay.getAmount());
    }
}
