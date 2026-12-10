package com.myparking.api.tenant.stay;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * Grava a {@link LicensePlate} como o texto normalizado ({@code ABC1234}) numa coluna {@code varchar}.
 * Na leitura, o construtor do record confere o formato de novo: uma placa inválida no banco (gravada
 * por fora da API) explodiria aqui, em vez de circular pelo sistema.
 */
@Converter
class LicensePlateConverter implements AttributeConverter<LicensePlate, String> {

    @Override
    public String convertToDatabaseColumn(LicensePlate plate) {
        return plate == null ? null : plate.value();
    }

    @Override
    public LicensePlate convertToEntityAttribute(String column) {
        return column == null ? null : new LicensePlate(column);
    }
}
