package com.myparking.api.platform.auth;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.UUID;

/**
 * Emite os tokens dos links de Convite e de redefinição (RN-12; OWASP Forgot Password Cheat Sheet).
 *
 * <ul>
 *   <li><b>Aleatório de verdade</b>: 32 bytes (256 bits) do {@link SecureRandom}, o gerador criptográfico
 *       do Java. Um {@code Random} comum ou um UUID v4 seriam previsíveis ou curtos demais.</li>
 *   <li><b>Base64url</b> sem {@code =}: só letras, números, {@code -} e {@code _}, seguros numa URL.</li>
 *   <li><b>Só o hash no banco</b> (SHA-256): quem lê o banco não tem o link.</li>
 *   <li><b>Um link válido por vez</b>: emitir um novo invalida os anteriores da mesma finalidade (o
 *       reenvio do Convite, RN-12).</li>
 * </ul>
 */
@Component
public class PasswordTokens {

    private static final int TOKEN_BYTES = 32;

    private final SecureRandom random = new SecureRandom();
    private final PasswordTokenRepository tokens;
    private final Clock clock;

    public PasswordTokens(PasswordTokenRepository tokens, Clock clock) {
        this.tokens = tokens;
        this.clock = clock;
    }

    /** Emite um token novo e devolve o texto dele, que só existe no e-mail. */
    @Transactional("authTransactionManager")
    public String issue(UUID userId, PasswordToken.Purpose purpose) {
        tokens.findByUserIdAndPurposeAndUsedAtIsNull(userId, purpose)
                .forEach(previous -> previous.markUsed(clock.instant()));
        byte[] raw = new byte[TOKEN_BYTES];
        random.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        tokens.save(new PasswordToken(hash(token), userId, purpose, clock.instant()));
        return token;
    }

    /** SHA-256 do texto do token: o que fica no banco e o que a busca usa. */
    static byte[] hash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 é obrigatório em toda JVM", e);
        }
    }
}
