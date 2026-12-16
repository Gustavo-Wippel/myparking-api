package com.myparking.api.shared.security;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.UUID;

/**
 * A "lista da portaria" (ADR 0011): depois da assinatura e das datas, confere no banco se a Sessão do
 * token ({@code sid}) ainda vale. É o que torna o logout e a revogação imediatos: o token continua
 * matematicamente válido até o {@code exp}, mas a Sessão dele não.
 *
 * <p>Roda por último na cadeia de validadores: um token com assinatura falsa ou vencido é recusado
 * antes, sem ir ao banco.
 */
class ActiveSessionValidator implements OAuth2TokenValidator<Jwt> {

    private static final OAuth2Error SESSION_ENDED =
            new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, "A Sessão do token não está ativa", null);

    private final SessionChecker sessions;

    ActiveSessionValidator(SessionChecker sessions) {
        this.sessions = sessions;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        UUID sessionId = uuid(jwt.getClaimAsString(JwtIssuer.SESSION_ID));
        UUID userId = uuid(jwt.getSubject());
        if (sessionId == null || userId == null || !sessions.isActive(sessionId, userId)) {
            return OAuth2TokenValidatorResult.failure(SESSION_ENDED);
        }
        return OAuth2TokenValidatorResult.success();
    }

    private static UUID uuid(String value) {
        try {
            return value == null ? null : UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
