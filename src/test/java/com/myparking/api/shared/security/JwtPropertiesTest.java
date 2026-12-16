package com.myparking.api.shared.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A chave do JWT é validada na subida, e as mensagens nunca mostram o valor (T1.1). */
class JwtPropertiesTest {

    private static final String GOOD = Base64.getEncoder().encodeToString(new byte[32]);

    @Test
    void aKeyOf256BitsBecomesAnHmacSha256Key() {
        JwtProperties properties = new JwtProperties(GOOD, "myparking", "myparking-api");

        assertThat(properties.secretKey().getAlgorithm()).isEqualTo("HmacSHA256");
        assertThat(properties.secretKey().getEncoded()).hasSize(32);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "${JWT_SECRET}"})
    void aMissingKeyStopsTheStartup(String secret) {
        assertThatThrownBy(() -> new JwtProperties(secret, "myparking", "myparking-api"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("JWT_SECRET não definida");
    }

    @Test
    void aKeyThatIsNotBase64StopsTheStartup() {
        assertThatThrownBy(() -> new JwtProperties("not base64 !!", "myparking", "myparking-api"))
                .hasMessageStartingWith("JWT_SECRET não é um Base64 válido");
    }

    @Test
    void aShortKeyStopsTheStartupWithoutShowingIt() {
        String shortKey = Base64.getEncoder().encodeToString("senha-bonita-de-31-caracteres!!".getBytes());

        assertThatThrownBy(() -> new JwtProperties(shortKey, "myparking", "myparking-api"))
                .hasMessageContaining("pelo menos 32 bytes")
                .hasMessageContaining("tem 31")
                .hasMessageNotContaining(shortKey)
                .hasMessageNotContaining("senha-bonita");
    }

    @Test
    void issuerAndAudienceAreRequired() {
        assertThatThrownBy(() -> new JwtProperties(GOOD, " ", "myparking-api")).hasMessageContaining("issuer");
        assertThatThrownBy(() -> new JwtProperties(GOOD, "myparking", null)).hasMessageContaining("audience");
    }
}
