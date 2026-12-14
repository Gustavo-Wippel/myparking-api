package com.myparking.api.tenant.pricing.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A RN-11 na entrada, com o mesmo Hibernate Validator do {@code @Valid}, sem subir o Spring. Cada caso
 * inválido aqui seria, sem a validação, um {@code 500} do domínio ou do banco (D32).
 */
class PriceRatesRequestValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    @Test
    void validValuesAndTheLimitsThemselvesPass() {
        assertThat(violations(15, "10.00", 15, "3.00", "50.00")).isEmpty();
        assertThat(violations(0, "0", 1, "0", "0")).isEmpty();
        assertThat(violations(1440, "9999.99", 1440, "9999.99", "9999.99")).isEmpty();
        assertThat(violations(15, "10.00", 15, "3.00", "10.00")).as("Teto igual à primeira hora").isEmpty();
    }

    @ParameterizedTest(name = "{5}: {6}")
    @CsvSource({
            "-1,   10.00,     15,   3.00, 50.00,     toleranceMinutes,          Tolerância negativa",
            "1441, 10.00,     15,   3.00, 50.00,     toleranceMinutes,          Tolerância acima de 24h",
            "15,   10.005,    15,   3.00, 50.00,     firstHourPrice,            três casas decimais",
            "15,   -0.01,     15,   3.00, 50.00,     firstHourPrice,            valor negativo",
            "15,   10.00,     0,    3.00, 50.00,     fractionMinutes,           Fração de zero minuto",
            "15,   10.00,     1441, 3.00, 50.00,     fractionMinutes,           Fração acima de 24h",
            "15,   10.00,     15,   3.00, 10000.00,  dailyCap,                  Teto acima de 9.999,99",
            "15,   10.00,     15,   3.00, 9.99,      dailyCapAtLeastFirstHour,  Teto menor que a primeira hora",
    })
    void whatRn11DoesNotAllowIsRefusedInTheRightField(int tolerance, String firstHour, int fraction,
                                                      String fractionPrice, String dailyCap, String field,
                                                      String why) {
        assertThat(violations(tolerance, firstHour, fraction, fractionPrice, dailyCap)).as(why).contains(field);
    }

    @Test
    void aMissingValueIsReportedOnceInItsField() {
        PriceRatesRequest request = new PriceRatesRequest(15, null, 15, new BigDecimal("3.00"), new BigDecimal("50.00"));

        // Sem a primeira hora, a regra do Teto não se aplica: um erro só, no campo que falta.
        assertThat(fieldsOf(validator.validate(request))).containsExactly("firstHourPrice");
    }

    @Test
    void theNestedValuesAreValidatedThroughTheTable() {
        PriceRatesRequest invalid = new PriceRatesRequest(15, new BigDecimal("10.005"), 15,
                new BigDecimal("3.00"), new BigDecimal("50.00"));

        Set<String> fields = fieldsOf(validator.validate(new PriceTableRequest(invalid, null)));

        assertThat(fields).containsExactlyInAnyOrder("car.firstHourPrice", "motorcycle");
    }

    private static Set<String> violations(int tolerance, String firstHour, int fraction, String fractionPrice,
                                          String dailyCap) {
        return fieldsOf(validator.validate(new PriceRatesRequest(tolerance, new BigDecimal(firstHour), fraction,
                new BigDecimal(fractionPrice), new BigDecimal(dailyCap))));
    }

    private static <T> Set<String> fieldsOf(Set<ConstraintViolation<T>> violations) {
        return violations.stream().map(v -> v.getPropertyPath().toString()).collect(Collectors.toSet());
    }
}
