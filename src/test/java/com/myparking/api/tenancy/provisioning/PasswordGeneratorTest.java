package com.myparking.api.tenancy.provisioning;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class PasswordGeneratorTest {

    private final PasswordGenerator generator = new PasswordGenerator();

    @Test
    void hasTheExpectedLengthAndOnlySafeCharacters() {
        String password = generator.generate();

        // Nada que possa quebrar o literal SQL do CREATE ROLE ... PASSWORD '...'.
        assertThat(password).hasSize(32).matches("^[A-Za-z0-9]{32}$");
    }

    @Test
    void neverRepeatsAcrossManyGenerations() {
        Set<String> passwords = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            passwords.add(generator.generate());
        }

        assertThat(passwords).hasSize(10_000);
    }

    @Test
    void usesTheWholeAlphabet() {
        // 10.000 senhas = 320.000 caracteres, ~5.160 esperados de cada um dos 62. Se algum nunca
        // aparecer, o sorteio está errado (ex.: um alfabeto cortado ou um índice com erro de um).
        Set<Character> seen = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            for (char c : generator.generate().toCharArray()) {
                seen.add(c);
            }
        }

        assertThat(seen).hasSize(PasswordGenerator.ALPHABET.length());
    }
}
