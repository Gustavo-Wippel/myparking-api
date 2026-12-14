package com.myparking.api.shared.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** A conferência da Sessão no fim da validação do token (T2.2, ADR 0011). */
class ActiveSessionValidatorTest {

    private static final UUID USER = UUID.randomUUID();
    private static final UUID SESSION = UUID.randomUUID();

    @Test
    void anActiveSessionOfTheSameUserPasses() {
        ActiveSessionValidator validator = new ActiveSessionValidator(
                (session, user) -> session.equals(SESSION) && user.equals(USER));

        assertThat(validator.validate(jwt(USER.toString(), SESSION.toString())).hasErrors()).isFalse();
    }

    @Test
    void anEndedSessionFails() {
        ActiveSessionValidator validator = new ActiveSessionValidator((session, user) -> false);

        assertThat(validator.validate(jwt(USER.toString(), SESSION.toString())).hasErrors()).isTrue();
    }

    @Test
    void missingOrMalformedIdsFailWithoutAskingTheDatabase() {
        ActiveSessionValidator validator = new ActiveSessionValidator((session, user) -> {
            throw new AssertionError("não deveria consultar");
        });

        assertThat(validator.validate(jwt(USER.toString(), "não-é-uuid")).hasErrors()).isTrue();
        assertThat(validator.validate(jwt("não-é-uuid", SESSION.toString())).hasErrors()).isTrue();
        assertThat(validator.validate(Jwt.withTokenValue("t").header("alg", "HS256").subject(USER.toString())
                .issuedAt(Instant.now()).build()).hasErrors()).isTrue();
    }

    private static Jwt jwt(String subject, String sessionId) {
        return Jwt.withTokenValue("t").header("alg", "HS256").subject(subject).claim(JwtIssuer.SESSION_ID, sessionId)
                .issuedAt(Instant.now()).build();
    }
}
