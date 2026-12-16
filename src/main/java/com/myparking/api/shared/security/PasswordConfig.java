package com.myparking.api.shared.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.text.Normalizer;
import java.util.Map;

/**
 * O hash das senhas (ADR 0016).
 *
 * <p><b>Argon2id</b>: um hash propositalmente lento e que exige memória (<i>memory-hard</i>). Placas de
 * vídeo testam bilhões de SHA-256 por segundo, mas cada tentativa de Argon2id ocupa 19 MiB: o ataque
 * por tentativa a uma base vazada fica caro. Os parâmetros são o mínimo do OWASP Password Storage Cheat
 * Sheet ({@code m=19456 KiB, t=2, p=1}); o padrão do Spring ({@code defaultsForSpringSecurity_v5_8},
 * 16 MiB) fica abaixo dele. O <i>salt</i> (16 bytes aleatórios, gerado pelo próprio encoder) faz a mesma
 * senha virar hashes diferentes, o que inutiliza tabelas pré-calculadas.
 *
 * <p><b>{@code DelegatingPasswordEncoder}</b>: o hash gravado começa com {@code {argon2}}. Se um dia o
 * algoritmo mudar, os hashes antigos continuam conferindo pelo prefixo deles, e os novos usam o novo.
 *
 * <p><b>NFC</b>: o NIST (SP 800-63B-4, 3.1.1.2) pede normalizar a senha antes do hash. "é" pode chegar
 * como um caractere só ou como "e" + acento combinado, conforme o teclado; sem normalizar, a mesma
 * senha digitada em outro aparelho não conferiria.
 */
@Configuration
public class PasswordConfig {

    static final String ARGON2 = "argon2";

    @Bean
    PasswordEncoder passwordEncoder() {
        Argon2PasswordEncoder argon2 = new Argon2PasswordEncoder(16, 32, 1, 19_456, 2);
        return new NfcPasswordEncoder(new DelegatingPasswordEncoder(ARGON2, Map.of(ARGON2, argon2)));
    }

    /** Normaliza a senha (NFC) antes de qualquer hash ou comparação. */
    public static String normalize(CharSequence password) {
        return password == null ? null : Normalizer.normalize(password, Normalizer.Form.NFC);
    }

    private record NfcPasswordEncoder(PasswordEncoder delegate) implements PasswordEncoder {

        @Override
        public String encode(CharSequence rawPassword) {
            return delegate.encode(normalize(rawPassword));
        }

        @Override
        public boolean matches(CharSequence rawPassword, String encodedPassword) {
            return delegate.matches(normalize(rawPassword), encodedPassword);
        }

        @Override
        public boolean upgradeEncoding(String encodedPassword) {
            return delegate.upgradeEncoding(encodedPassword);
        }
    }
}
