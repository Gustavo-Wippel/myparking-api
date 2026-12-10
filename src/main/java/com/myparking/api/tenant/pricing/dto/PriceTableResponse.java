package com.myparking.api.tenant.pricing.dto;

import com.myparking.api.tenant.pricing.PriceRates;
import com.myparking.api.tenant.pricing.PriceTableVersion;

import java.math.BigDecimal;
import java.time.Instant;

/** A versão vigente da Tabela de preços de uma Unidade. */
public record PriceTableResponse(long id, long unitId, Instant validFrom, Rates car, Rates motorcycle) {

    /**
     * {@code getUnit().getId()} não lê a Unidade do banco: num proxy LAZY, o Hibernate já sabe o id
     * (veio da coluna {@code unit_id}) e o devolve sem SELECT, mesmo depois de fechada a transação.
     */
    public static PriceTableResponse from(PriceTableVersion version) {
        return new PriceTableResponse(version.getId(), version.getUnit().getId(), version.getValidFrom(),
                Rates.from(version.getCar()), Rates.from(version.getMotorcycle()));
    }

    /** Os valores de um tipo de veículo, como entram no PUT. */
    public record Rates(int toleranceMinutes, BigDecimal firstHourPrice, int fractionMinutes,
                        BigDecimal fractionPrice, BigDecimal dailyCap) {

        static Rates from(PriceRates rates) {
            return new Rates(rates.toleranceMinutes(), rates.firstHourPrice(), rates.fractionMinutes(),
                    rates.fractionPrice(), rates.dailyCap());
        }
    }
}
