package com.myparking.api.platform.auth;

import com.myparking.api.shared.security.SecretTokens;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.UUID;

/**
 * Emite os tokens dos links de Convite e de redefinição (RN-12; OWASP Forgot Password Cheat Sheet). O
 * segredo e o hash vêm de {@link SecretTokens}: 256 bits aleatórios, e só o SHA-256 no banco.
 *
 * <p><b>Um link válido por vez</b>: emitir um novo invalida os anteriores da mesma finalidade (o reenvio
 * do Convite, RN-12).
 */
@Component
public class PasswordTokens {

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
        String token = SecretTokens.generate();
        tokens.save(new PasswordToken(hash(token), userId, purpose, clock.instant()));
        return token;
    }

    /** SHA-256 do texto do token: o que fica no banco e o que a busca usa. */
    static byte[] hash(String token) {
        return SecretTokens.hash(token);
    }
}
