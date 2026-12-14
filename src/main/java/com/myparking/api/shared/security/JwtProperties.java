package com.myparking.api.shared.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.util.Base64;

/**
 * Configuração do JWT ({@code myparking.jwt.*}, ADR 0011).
 *
 * <p><b>A chave HS256.</b> No HMAC, a mesma chave assina e confere: quem a tem emite tokens de qualquer
 * Empresa. Por isso ela vem só de variável de ambiente ({@code JWT_SECRET}) e precisa ter pelo menos
 * 256 bits <b>aleatórios</b> (RFC 8725, seção 3.5; OWASP: "pelo menos o tamanho da saída do hash").
 * Uma senha "bonita" como chave permite descobrir a chave por tentativa a partir de um token qualquer.
 * A validação roda na criação do bean (fail fast): sem uma chave boa, a API não sobe. As mensagens
 * nunca incluem o valor.
 *
 * @param secret   a chave, em Base64 (gere com {@code openssl rand -base64 32})
 * @param issuer   o {@code iss} dos tokens: quem emitiu
 * @param audience o {@code aud} dos tokens: para quem são (a validação recusa outro valor, RFC 8725 3.9)
 */
@ConfigurationProperties("myparking.jwt")
public record JwtProperties(String secret, String issuer, String audience) {

    /** 256 bits: o tamanho da saída do SHA-256, o mínimo para o HS256. */
    static final int MIN_KEY_BYTES = 32;

    public JwtProperties {
        decode(secret); // só valida; o record guarda o texto, e a chave é montada em secretKey()
        if (issuer == null || issuer.isBlank()) {
            throw new IllegalStateException("myparking.jwt.issuer não definido");
        }
        if (audience == null || audience.isBlank()) {
            throw new IllegalStateException("myparking.jwt.audience não definido");
        }
    }

    /** A chave para o algoritmo HmacSHA256 (o "HS256" do cabeçalho do JWT). */
    public SecretKey secretKey() {
        return new SecretKeySpec(decode(secret), "HmacSHA256");
    }

    private static byte[] decode(String base64) {
        if (base64 == null || base64.isBlank() || base64.contains("${")) {
            throw new IllegalStateException("JWT_SECRET não definida. Gere com: openssl rand -base64 32");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("JWT_SECRET não é um Base64 válido. Gere com: openssl rand -base64 32");
        }
        if (bytes.length < MIN_KEY_BYTES) {
            throw new IllegalStateException("JWT_SECRET precisa ter pelo menos " + MIN_KEY_BYTES
                    + " bytes (256 bits) aleatórios, mas tem " + bytes.length
                    + ". Gere com: openssl rand -base64 32");
        }
        return bytes;
    }
}
