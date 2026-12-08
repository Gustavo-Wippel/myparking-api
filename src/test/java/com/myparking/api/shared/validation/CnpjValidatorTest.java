package com.myparking.api.shared.validation;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** O algoritmo dos dígitos verificadores, isolado (sem Bean Validation). */
class CnpjValidatorTest {

    @ParameterizedTest(name = "válido: {0}")
    @ValueSource(strings = {
            "11222333000181", // numérico clássico (11.222.333/0001-81)
            "11444777000161", // numérico clássico (11.444.777/0001-61)
            "12ABC34501DE35"  // alfanumérico: exemplo oficial da Receita (12.ABC.345/01DE-35)
    })
    void acceptsValidCheckDigits(String cnpj) {
        assertThat(CnpjValidator.hasValidCheckDigits(cnpj)).isTrue();
    }

    @ParameterizedTest(name = "inválido: {0}")
    @ValueSource(strings = {
            "11222333000182", // 2º dígito errado
            "11222333000191", // 1º dígito errado
            "12ABC34501DE36", // alfanumérico com o 2º dígito errado
            "12ABC34501DF35", // uma letra trocada (F no lugar de E)
            "00000000000000", // todos iguais: passa no cálculo, mas não existe
            "11111111111111"
    })
    void rejectsWrongCheckDigits(String cnpj) {
        assertThat(CnpjValidator.hasValidCheckDigits(cnpj)).isFalse();
    }
}
