package com.myparking.api.platform;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TenantSpecificationsTest {

    @Test
    void oTermoViraContemComOsCuringasDigitadosComoTextoLiteral() {
        assertThat(TenantSpecifications.contains("demo")).isEqualTo("%demo%");
        assertThat(TenantSpecifications.contains("%")).isEqualTo("%\\%%");
        assertThat(TenantSpecifications.contains("a_b")).isEqualTo("%a\\_b%");
        assertThat(TenantSpecifications.contains("c:\\")).as("a barra é escapada antes das outras")
                .isEqualTo("%c:\\\\%");
    }
}
