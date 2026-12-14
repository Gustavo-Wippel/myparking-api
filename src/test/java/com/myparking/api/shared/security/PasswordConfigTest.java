package com.myparking.api.shared.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;

/** O hash das senhas: Argon2id com prefixo, salt aleatório e normalização NFC (T1.2, ADR 0016). */
class PasswordConfigTest {

    private final PasswordEncoder encoder = new PasswordConfig().passwordEncoder();

    @Test
    void theHashSaysWhichAlgorithmAndParametersWereUsed() {
        String hash = encoder.encode("Senha-Forte-2026!");

        // {argon2} é o id do DelegatingPasswordEncoder; o resto é o formato PHC do Argon2.
        assertThat(hash).startsWith("{argon2}$argon2id$v=19$m=19456,t=2,p=1$");
        assertThat(hash).doesNotContain("Senha-Forte-2026!");
    }

    @Test
    void theSamePasswordBecomesDifferentHashesBecauseOfTheSalt() {
        String first = encoder.encode("Senha-Forte-2026!");
        String second = encoder.encode("Senha-Forte-2026!");

        assertThat(first).isNotEqualTo(second);
        assertThat(encoder.matches("Senha-Forte-2026!", first)).isTrue();
        assertThat(encoder.matches("Senha-Forte-2026!", second)).isTrue();
    }

    @Test
    void aWrongPasswordDoesNotMatch() {
        String hash = encoder.encode("Senha-Forte-2026!");

        assertThat(encoder.matches("senha-forte-2026!", hash)).isFalse();
        assertThat(encoder.matches("Senha-Forte-2026", hash)).isFalse();
    }

    @Test
    void anAccentTypedInTwoWaysIsTheSamePassword() {
        String composed = "Café-com-leite-2026!";      // "é" como um caractere só
        String decomposed = "Café-com-leite-2026!";   // "e" + acento agudo combinado
        assertThat(composed).isNotEqualTo(decomposed);

        assertThat(encoder.matches(decomposed, encoder.encode(composed))).isTrue();
    }

    @Test
    void theWholePasswordCountsWithNoTruncation() {
        // O bcrypt ignora o que passa de 72 bytes; o Argon2 não tem esse limite.
        String base = "A1!" + "x".repeat(80);
        String hash = encoder.encode(base + "a");

        assertThat(encoder.matches(base + "b", hash)).isFalse();
    }
}
