package com.myparking.api.tenant.pricing;

import jakarta.persistence.Embeddable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.Objects;

/**
 * Os valores de uma Tabela de preços para UM tipo de veículo (RN-11): a Tabela de uma Unidade tem um
 * {@code PriceRates} para carro e outro para moto (T3.2).
 *
 * <p>Imutável e sempre válido: o construtor recusa o que a RN-11 não permite. A resposta {@code 400}
 * com os campos errados vem antes, da validação do corpo da requisição (T3.2); se uma destas checagens
 * disparar, é bug, e vira {@code 500} (decisão 2A da T3.1, como os CHECKs do banco, P6).
 *
 * <p>Dinheiro em reais com duas casas, sem arredondamento (ADR 0009): {@code 10} e {@code 10.000} viram
 * {@code 10.00}; {@code 10.005} é recusado, porque guardá-lo exigiria arredondar.
 *
 * <p>{@code @Embeddable}: na T3.2, a versão da Tabela de preços guarda dois destes (carro e moto) nas
 * próprias colunas. O Hibernate monta o record pelo construtor, então as checagens acima também valem
 * para o que é lido do banco.
 *
 * @param toleranceMinutes Tolerância: até quanto tempo a Estadia não é cobrada, de 0 a 1.440
 * @param firstHourPrice   valor da primeira hora (60 minutos, sempre)
 * @param fractionMinutes  duração da Fração, de 1 a 1.440
 * @param fractionPrice    valor de cada Fração começada depois da primeira hora
 * @param dailyCap         Teto diário: o máximo a cada 24 horas, nunca menor que a primeira hora
 */
@Embeddable
public record PriceRates(int toleranceMinutes, BigDecimal firstHourPrice, int fractionMinutes,
                         BigDecimal fractionPrice, BigDecimal dailyCap) {

    static final int MAX_MINUTES = 1440;
    static final BigDecimal MAX_PRICE = new BigDecimal("9999.99");

    private static final Duration FIRST_HOUR = Duration.ofHours(1);
    private static final Duration PERIOD = Duration.ofDays(1);
    private static final BigDecimal FREE = BigDecimal.ZERO.setScale(2);

    public PriceRates {
        requireMinutes(toleranceMinutes, 0, "Tolerância");
        requireMinutes(fractionMinutes, 1, "Duração da Fração");
        firstHourPrice = money(firstHourPrice, "Valor da primeira hora");
        fractionPrice = money(fractionPrice, "Valor da Fração");
        dailyCap = money(dailyCap, "Teto diário");
        if (dailyCap.compareTo(firstHourPrice) < 0) {
            throw new IllegalArgumentException("Teto diário (" + dailyCap
                    + ") menor que o valor da primeira hora (" + firstHourPrice + ")");
        }
    }

    /**
     * O valor de uma Estadia que durou {@code duration} (RN-12). Função pura: depende só dos valores
     * desta tabela e da duração, sem banco nem relógio.
     *
     * <ol>
     *   <li>Até a Tolerância, inclusive, não se cobra nada.</li>
     *   <li>Cada período completo de 24 horas, contado do Check-in, custa um Teto diário.</li>
     *   <li>O que sobra custa a primeira hora mais uma Fração por intervalo começado depois dela,
     *       limitado a um Teto diário. A Tolerância não se repete nos períodos seguintes.</li>
     * </ol>
     *
     * @throws IllegalArgumentException com duração negativa: quem chama corrige os relógios
     *                                  descompassados antes (D33, no Checkout)
     */
    public BigDecimal priceFor(Duration duration) {
        Objects.requireNonNull(duration, "duration");
        if (duration.isNegative()) {
            throw new IllegalArgumentException("Duração negativa: " + duration);
        }
        if (duration.compareTo(Duration.ofMinutes(toleranceMinutes)) <= 0) {
            return FREE;
        }
        long fullPeriods = duration.toDays(); // períodos de 24h exatas: o Instant não tem horário de verão
        Duration rest = duration.minus(PERIOD.multipliedBy(fullPeriods));

        BigDecimal price = dailyCap.multiply(BigDecimal.valueOf(fullPeriods));
        if (!rest.isZero()) {
            price = price.add(priceOfAnIncompletePeriod(rest));
        }
        return price;
    }

    /** Primeira hora + Frações começadas, até o Teto diário. {@code rest} tem menos de 24 horas. */
    private BigDecimal priceOfAnIncompletePeriod(Duration rest) {
        Duration afterFirstHour = rest.minus(FIRST_HOUR);
        long fractions = afterFirstHour.isPositive()
                // ceilDiv: uma Fração começada é cobrada inteira (1 segundo depois já conta).
                // Em nanossegundos, que cabem num long com folga para menos de 24 horas.
                ? Math.ceilDiv(afterFirstHour.toNanos(), Duration.ofMinutes(fractionMinutes).toNanos())
                : 0;
        BigDecimal price = firstHourPrice.add(fractionPrice.multiply(BigDecimal.valueOf(fractions)));
        return price.min(dailyCap);
    }

    private static void requireMinutes(int minutes, int min, String field) {
        if (minutes < min || minutes > MAX_MINUTES) {
            throw new IllegalArgumentException(field + " fora do intervalo de " + min + " a " + MAX_MINUTES
                    + " minutos: " + minutes);
        }
    }

    /**
     * Duas casas sem arredondar: {@code RoundingMode.UNNECESSARY} faz o {@code setScale} lançar
     * {@link ArithmeticException} em vez de arredondar quando a terceira casa não é zero.
     */
    private static BigDecimal money(BigDecimal value, String field) {
        Objects.requireNonNull(value, field);
        BigDecimal twoPlaces;
        try {
            twoPlaces = value.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException(field + " com mais de duas casas decimais: " + value, e);
        }
        if (twoPlaces.signum() < 0 || twoPlaces.compareTo(MAX_PRICE) > 0) {
            throw new IllegalArgumentException(field + " fora do intervalo de 0,00 a 9.999,99: " + value);
        }
        return twoPlaces;
    }
}
