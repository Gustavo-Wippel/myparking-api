package com.myparking.api.tenant.stay;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LicensePlateTest {

    private static final Pattern INPUT = Pattern.compile(LicensePlate.INPUT_REGEX);

    @ParameterizedTest(name = "\"{0}\" → {1}")
    @CsvSource(delimiter = '|', value = {
            "abc-1234   | ABC1234",   // antigo, com hífen, minúsculas
            "ABC1234    | ABC1234",   // antigo, já normalizada
            "abc1d23    | ABC1D23",   // Mercosul, minúsculas
            "ABC-1D23   | ABC1D23",   // Mercosul com hífen: aceito também
            "Abc1234    | ABC1234",   // caixa misturada
            "'  abc1234 ' | ABC1234", // espaços nas pontas
    })
    void validPlatesAreNormalized(String typed, String normalized) {
        assertThat(LicensePlate.of(typed).value()).isEqualTo(normalized);
    }

    @ParameterizedTest(name = "\"{0}\"")
    @ValueSource(strings = {
            "ABC12345",   // um número a mais
            "AB1234",     // uma letra a menos
            "ABCD123",    // quatro letras
            "1BC1234",    // começa com número
            "ABC1DD3",    // duas letras no meio
            "ABC 1234",   // espaço no meio
            "ABC--1234",  // dois hífens
            "ABC-12-34",  // hífen fora do lugar
            "ABC1234-",   // hífen no fim
            "ÁBC1234",    // letra com acento
            "",
    })
    void otherFormatsAreRefused(String typed) {
        assertThatThrownBy(() -> LicensePlate.of(typed)).isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * As duas camadas concordam: o {@code @Pattern} do DTO (T4.2) aceita exatamente o que o domínio
     * aceita. Se um dia uma mudar sem a outra, este teste falha, em vez de uma placa passar no DTO e
     * virar 500 no domínio.
     */
    @ParameterizedTest(name = "\"{0}\"")
    @ValueSource(strings = {"abc-1234", "ABC1234", "abc1d23", "ABC-1D23", "  abc1234 ", "ABC12345", "AB1234",
            "ABCD123", "1BC1234", "ABC1DD3", "ABC 1234", "ABC--1234", "ABC-12-34", "ABC1234-", "ÁBC1234", ""})
    void theInputRegexAndTheDomainAgree(String typed) {
        boolean domainAccepts;
        try {
            LicensePlate.of(typed);
            domainAccepts = true;
        } catch (IllegalArgumentException e) {
            domainAccepts = false;
        }
        assertThat(INPUT.matcher(typed).matches()).isEqualTo(domainAccepts);
    }

    @Test
    void twoPlatesWithTheSameValueAreEqual() {
        assertThat(LicensePlate.of("abc-1234")).isEqualTo(LicensePlate.of("ABC1234"))
                .hasSameHashCodeAs(LicensePlate.of("ABC1234"));
        assertThat(LicensePlate.of("ABC1234")).hasToString("ABC1234");
    }

    @Test
    void theConstructorOnlyTakesTheNormalizedForm() {
        assertThatThrownBy(() -> new LicensePlate("abc-1234")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LicensePlate.of(null)).isInstanceOf(NullPointerException.class);
    }
}
