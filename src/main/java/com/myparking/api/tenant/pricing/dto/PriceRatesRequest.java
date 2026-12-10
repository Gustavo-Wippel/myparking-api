package com.myparking.api.tenant.pricing.dto;

import com.myparking.api.tenant.pricing.PriceRates;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/**
 * Os valores de um tipo de veículo no corpo de {@code PUT /units/{id}/price-table} (RN-11). Aqui está
 * o {@code 400} campo a campo; o {@link PriceRates} confere as mesmas regras como última defesa
 * (decisão 2A da T3.1).
 *
 * <p>Dinheiro em {@link BigDecimal} desde a entrada: o Jackson lê o número do JSON direto para ele, sem
 * passar por {@code double}, que não guarda 10,10 exatamente. Minutos em {@link Integer}, e não
 * {@code int}: um campo ausente vira {@code null} e cai no {@code @NotNull}, em vez de virar 0 calado.
 */
public record PriceRatesRequest(

        @NotNull(message = "Tolerância é obrigatória")
        @Min(value = 0, message = "Tolerância deve ser de 0 a 1440 minutos")
        @Max(value = 1440, message = "Tolerância deve ser de 0 a 1440 minutos")
        Integer toleranceMinutes,

        @NotNull(message = "Valor da primeira hora é obrigatório")
        @DecimalMin(value = "0.00", message = "Valor da primeira hora deve ser de 0,00 a 9.999,99")
        @DecimalMax(value = "9999.99", message = "Valor da primeira hora deve ser de 0,00 a 9.999,99")
        @Digits(integer = 4, fraction = 2, message = "Valor da primeira hora deve ter no máximo duas casas decimais")
        BigDecimal firstHourPrice,

        @NotNull(message = "Duração da Fração é obrigatória")
        @Min(value = 1, message = "Duração da Fração deve ser de 1 a 1440 minutos")
        @Max(value = 1440, message = "Duração da Fração deve ser de 1 a 1440 minutos")
        Integer fractionMinutes,

        @NotNull(message = "Valor da Fração é obrigatório")
        @DecimalMin(value = "0.00", message = "Valor da Fração deve ser de 0,00 a 9.999,99")
        @DecimalMax(value = "9999.99", message = "Valor da Fração deve ser de 0,00 a 9.999,99")
        @Digits(integer = 4, fraction = 2, message = "Valor da Fração deve ter no máximo duas casas decimais")
        BigDecimal fractionPrice,

        @NotNull(message = "Teto diário é obrigatório")
        @DecimalMin(value = "0.00", message = "Teto diário deve ser de 0,00 a 9.999,99")
        @DecimalMax(value = "9999.99", message = "Teto diário deve ser de 0,00 a 9.999,99")
        @Digits(integer = 4, fraction = 2, message = "Teto diário deve ter no máximo duas casas decimais")
        BigDecimal dailyCap
) {

    /**
     * A regra entre dois campos (RN-11). O Bean Validation trata um método {@code isXxx()} como uma
     * propriedade, e o erro sai no campo {@code dailyCapAtLeastFirstHour}. Com um dos dois valores
     * ausente, a regra não se aplica: o {@code @NotNull} do campo já reclama.
     */
    @AssertTrue(message = "Teto diário deve ser maior ou igual ao valor da primeira hora")
    public boolean isDailyCapAtLeastFirstHour() {
        return dailyCap == null || firstHourPrice == null || dailyCap.compareTo(firstHourPrice) >= 0;
    }

    public PriceRates toRates() {
        return new PriceRates(toleranceMinutes, firstHourPrice, fractionMinutes, fractionPrice, dailyCap);
    }
}
