package com.myparking.api.tenant.pricing;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * O cálculo da RN-12 e as validações da RN-11. Sem Spring: o {@code PriceRates} é um objeto comum, e
 * os 30 e poucos casos rodam em milissegundos.
 *
 * <p>Os valores esperados são comparados com {@code isEqualTo}, que no {@code BigDecimal} confere também
 * a escala: {@code 10.00} passa e {@code 10.0} não. Assim, cada caso também prova as duas casas.
 */
class PriceRatesTest {

    /** A tabela de exemplo da análise 002 (RN-12). */
    private static final PriceRates EXAMPLE = rates(15, "10.00", 15, "3.00", "50.00");

    @ParameterizedTest(name = "{0} → R$ {1}")
    @CsvSource({
            "PT10M,      0.00",   // dentro da Tolerância
            "PT15M,      0.00",   // a Tolerância inclui o limite
            "PT15M1S,   10.00",   // passou: primeira hora inteira, sem descontar os 15 min
            "PT1H,      10.00",   // só a primeira hora
            "PT1H0M1S,  13.00",   // uma Fração começada é cobrada inteira
            "PT2H20M,   28.00",   // 10 + 6 Frações × 3
            "PT9H,      50.00",   // 10 + 32 × 3 = 106, limitado ao Teto diário
            "PT24H,     50.00",   // um período completo
            "PT24H10M,  60.00",   // 50 + primeira hora, sem nova Tolerância
            "PT26H,     72.00",   // 50 + (10 + 4 × 3)
    })
    void theExamplesOfTheAnalysis(Duration duration, BigDecimal expected) {
        assertThat(EXAMPLE.priceFor(duration)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} → R$ {1}")
    @CsvSource({
            "PT0S,         0.00",   // Check-in e Checkout no mesmo segundo
            "PT48H,      100.00",   // dois períodos completos, nada sobrando
            "PT48H15M,   110.00",   // no terceiro período, 15 min já cobram a primeira hora
            "PT71H59M59S, 150.00",  // três Tetos, o último por limite
            "P30D,      1500.00",   // um mês: 30 Tetos
    })
    void severalDays(Duration duration, BigDecimal expected) {
        assertThat(EXAMPLE.priceFor(duration)).isEqualTo(expected);
    }

    @Test
    void withoutToleranceOneSecondAlreadyChargesTheFirstHour() {
        PriceRates noTolerance = rates(0, "10.00", 15, "3.00", "50.00");

        assertThat(noTolerance.priceFor(Duration.ZERO)).isEqualTo("0.00");
        assertThat(noTolerance.priceFor(Duration.ofSeconds(1))).isEqualTo("10.00");
    }

    @Test
    void aFractionThatDoesNotDivideTheHourCountsStartedIntervals() {
        PriceRates sevenMinutes = rates(15, "10.00", 7, "2.00", "50.00");

        // 10 min depois da primeira hora: um intervalo de 7 completo e outro começado
        assertThat(sevenMinutes.priceFor(Duration.ofMinutes(70))).isEqualTo("14.00");
        assertThat(sevenMinutes.priceFor(Duration.ofMinutes(74))).isEqualTo("14.00");
        assertThat(sevenMinutes.priceFor(Duration.ofMinutes(74).plusSeconds(1))).isEqualTo("16.00");
    }

    @Test
    void aFreeTableChargesNothing() {
        PriceRates free = rates(0, "0", 15, "0", "0");

        assertThat(free.priceFor(Duration.ofDays(3).plusHours(5))).isEqualTo("0.00");
    }

    /**
     * Duas propriedades que valem para QUALQUER duração, conferidas segundo a segundo em 49 horas
     * (176.400 durações): o valor nunca diminui quando a Estadia fica mais longa, e nunca passa de um
     * Teto diário por período de 24 horas começado.
     */
    @Test
    void thePriceNeverDropsAndNeverPassesTheCapOfEachStartedPeriod() {
        BigDecimal previous = BigDecimal.ZERO;
        for (long second = 0; second <= 49 * 3600; second++) {
            BigDecimal price = EXAMPLE.priceFor(Duration.ofSeconds(second));
            long startedPeriods = Math.ceilDiv(second, 24 * 3600);

            assertThat(price).as("em %d s", second).isGreaterThanOrEqualTo(previous)
                    .isLessThanOrEqualTo(new BigDecimal("50.00").multiply(BigDecimal.valueOf(startedPeriods)));
            previous = price;
        }
    }

    @Test
    void aNegativeDurationIsABugOfWhoCalls() {
        assertThatThrownBy(() -> EXAMPLE.priceFor(Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("negativa");
    }

    // Validações da RN-11 (o 400 por campo vem do DTO, na T3.2; aqui é a última defesa)

    @Test
    void moneyIsKeptWithTwoPlacesWithoutRounding() {
        PriceRates rates = rates(15, "10", 15, "3.000", "50.5");

        assertThat(rates.firstHourPrice()).isEqualTo("10.00");
        assertThat(rates.fractionPrice()).isEqualTo("3.00");
        assertThat(rates.dailyCap()).isEqualTo("50.50");
    }

    @Test
    void theLimitsThemselvesAreAccepted() {
        PriceRates rates = rates(1440, "9999.99", 1440, "9999.99", "9999.99");

        assertThat(rates.toleranceMinutes()).isEqualTo(1440);
        assertThat(rates(0, "0.00", 1, "0.00", "0.00").fractionMinutes()).isEqualTo(1);
    }

    @ParameterizedTest(name = "{5}")
    @CsvSource({
            "15, 10.005, 15, 3.00,     50.00,   primeira hora com três casas",
            "15, 10.00,  15, 0.001,    50.00,   Fração com três casas",
            "15, -0.01,  15, 3.00,     50.00,   primeira hora negativa",
            "15, 10.00,  15, 3.00,     10000.00, Teto acima de 9.999,99",
            "-1, 10.00,  15, 3.00,     50.00,   Tolerância negativa",
            "1441, 10.00, 15, 3.00,    50.00,   Tolerância acima de 24h",
            "15, 10.00,  0,  3.00,     50.00,   Fração de zero minuto",
            "15, 10.00,  1441, 3.00,   50.00,   Fração acima de 24h",
            "15, 10.00,  15, 3.00,     9.99,    Teto menor que a primeira hora",
    })
    void whatRn11DoesNotAllowIsRefused(int tolerance, String firstHour, int fraction, String fractionPrice,
                                       String dailyCap, String why) {
        assertThatThrownBy(() -> rates(tolerance, firstHour, fraction, fractionPrice, dailyCap))
                .as(why)
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aMissingValueIsRefused() {
        assertThatThrownBy(() -> new PriceRates(15, null, 15, BigDecimal.ONE, BigDecimal.TEN))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("primeira hora");
    }

    private static PriceRates rates(int tolerance, String firstHour, int fraction, String fractionPrice,
                                    String dailyCap) {
        return new PriceRates(tolerance, new BigDecimal(firstHour), fraction, new BigDecimal(fractionPrice),
                new BigDecimal(dailyCap));
    }
}
