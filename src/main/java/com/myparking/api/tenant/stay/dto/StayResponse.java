package com.myparking.api.tenant.stay.dto;

import com.myparking.api.tenant.stay.Stay;
import com.myparking.api.tenant.user.TenantUser;
import com.myparking.api.vehicle.VehicleType;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Uma Estadia. {@code checkOutAt}, {@code amount} e {@code checkOutBy} ficam nulos enquanto ela está em
 * aberto.
 *
 * <p>Os ids da Unidade e da versão da Tabela saem dos proxies LAZY sem SELECT: o Hibernate já os
 * conhece pelas colunas {@code unit_id} e {@code price_table_version_id}. Os nomes de quem fez já vêm
 * carregados pelo service (o {@code @EntityGraph} ou, no Checkout, dentro da transação).
 *
 * @param checkInBy  o nome de quem fez o Check-in (RF-12); nulo nas Estadias de antes da T6.1. O nome de
 *                   hoje do cadastro: revogar o Vínculo não o apaga (RN-19)
 * @param checkOutBy o nome de quem fez o Checkout
 */
public record StayResponse(long id, long unitId, long priceTableVersionId, String licensePlate, String brand,
                           String model, VehicleType vehicleType, Instant checkInAt, Instant checkOutAt,
                           BigDecimal amount, String checkInBy, String checkOutBy) {

    public static StayResponse from(Stay stay) {
        return new StayResponse(stay.getId(), stay.getUnit().getId(), stay.getPriceTableVersion().getId(),
                stay.getLicensePlate().value(), stay.getBrand(), stay.getModel(), stay.getVehicleType(),
                stay.getCheckInAt(), stay.getCheckOutAt(), stay.getAmount(), nameOf(stay.getCheckInBy()),
                nameOf(stay.getCheckOutBy()));
    }

    private static String nameOf(TenantUser user) {
        return user == null ? null : user.getName();
    }
}
