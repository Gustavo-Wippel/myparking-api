package com.myparking.api.shared.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Segredos aleatórios de uso único: os links de Convite e de redefinição (T3.2) e o tíquete de login
 * (T4.1).
 *
 * <ul>
 *   <li><b>Aleatório de verdade</b>: 32 bytes (256 bits) do {@link SecureRandom}, o gerador criptográfico
 *       do Java. Um {@code Random} comum ou um UUID v4 seriam previsíveis ou curtos demais.</li>
 *   <li><b>Base64url</b> sem {@code =}: só letras, números, {@code -} e {@code _}, seguros numa URL.</li>
 *   <li><b>Só o hash no banco</b> (SHA-256): quem lê o banco não tem o segredo. Hash rápido é o certo
 *       aqui: com 256 bits aleatórios não há dicionário para testar; o Argon2 é para senhas escolhidas por
 *       pessoas.</li>
 * </ul>
 */
public final class SecretTokens {

    private static final int BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private SecretTokens() {
    }

    /** Um segredo novo, em Base64url (43 caracteres). */
    public static String generate() {
        byte[] raw = new byte[BYTES];
        RANDOM.nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    /** SHA-256 do texto do segredo: o que fica no banco e o que a busca usa. */
    public static byte[] hash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 é obrigatório em toda JVM", e);
        }
    }
}
