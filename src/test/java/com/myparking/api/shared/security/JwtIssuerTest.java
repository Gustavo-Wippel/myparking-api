package com.myparking.api.shared.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** O token emitido (T2.1, ADR 0011): HS256, as claims combinadas e nada sensível. */
class JwtIssuerTest {

    private final JwtProperties properties = new JwtProperties(
            Base64.getEncoder().encodeToString(new byte[32]), "myparking", "myparking-api");
    private final JwtConfig config = new JwtConfig();
    private final JwtIssuer issuer = new JwtIssuer(config.jwtEncoder(properties), properties);
    private final JwtDecoder decoder = config.jwtDecoder(properties, (session, user) -> true);

    @Test
    void theTokenCarriesTheSessionAndNothingElse() {
        UUID user = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

        String token = issuer.issue(user, session, "PLATFORM_ADMIN", null, now, now.plusSeconds(4 * 3600));
        Jwt jwt = decoder.decode(token);

        assertThat(jwt.getSubject()).isEqualTo(user.toString());
        assertThat(jwt.getClaimAsString(JwtIssuer.SESSION_ID)).isEqualTo(session.toString());
        assertThat(jwt.getClaimAsString(JwtIssuer.ROLE)).isEqualTo("PLATFORM_ADMIN");
        assertThat(jwt.hasClaim(JwtIssuer.TENANT)).isFalse();
        // getIssuer() converteria para URL; o iss é texto simples, o que a RFC 7519 permite (StringOrURI).
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("myparking");
        assertThat(jwt.getAudience()).containsExactly("myparking-api");
        assertThat(jwt.getExpiresAt()).isEqualTo(now.plusSeconds(4 * 3600));
        assertThat(jwt.getClaims().keySet())
                .containsExactlyInAnyOrder("iss", "aud", "sub", "iat", "exp", "sid", "role");
    }

    @Test
    void theHeaderSaysHs256AndThePayloadIsReadableByAnyone() {
        Instant now = Instant.now();
        String token = issuer.issue(UUID.randomUUID(), UUID.randomUUID(), "MANAGER", "centro", now,
                now.plusSeconds(60));

        String[] parts = token.split("\\.");
        assertThat(parts).hasSize(3);
        String header = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        assertThat(header).contains("\"alg\":\"HS256\"");
        // Assinado não é cifrado: o conteúdo é só Base64.
        assertThat(payload).contains("\"tenant\":\"centro\"").contains("\"role\":\"MANAGER\"");
    }
}
