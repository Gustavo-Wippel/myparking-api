package com.myparking.api;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A validação do token e da Sessão em cada requisição; logout e "quem sou eu" (T2.2; RF-02, RF-03, RN-07,
 * RN-08; ADRs 0011 e 0012).
 */
class SessionIT extends AbstractIntegrationTest {

    @Test
    void meTellsWhoIsInTheSession() {
        Reply reply = me(withCookie(loginCookie(ADMIN_EMAIL, ADMIN_PASSWORD)));

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body()).contains("\"email\":\"" + ADMIN_EMAIL + "\"").contains("\"role\":\"PLATFORM_ADMIN\"")
                .contains("\"name\":\"Admin da plataforma\"").doesNotContain("tenantName");
    }

    @Test
    void withoutASessionTheAnswerIs401InTheApiFormat() {
        Reply reply = me(headers -> {
        });

        assertThat(reply.status()).isEqualTo(401);
        assertThat(reply.body()).contains("\"code\":\"UNAUTHENTICATED\"").contains("\"requestId\":\"");
    }

    @Test
    void afterLogoutTheSameCookieNoLongerWorks() throws SQLException {
        Login session = login(ADMIN_EMAIL, ADMIN_PASSWORD);
        String cookie = session.sessionCookie();

        Reply logout = call(HttpMethod.POST, "/auth/logout", null, null, session.headers());

        assertThat(logout.status()).isEqualTo(204);
        assertThat(logout.headers().get(HttpHeaders.SET_COOKIE))
                .anySatisfy(header -> assertThat(header).startsWith("__Host-session=;").contains("Max-Age=0"));
        assertThat(me(withCookie(cookie)).status()).as("a cópia do token também morre").isEqualTo(401);
        assertThat(revokeReason(sessionIdOf(cookie))).isEqualTo("LOGOUT");
    }

    @Test
    void aSessionEndedInTheDatabaseDropsTheTokenOnTheNextRequest() throws SQLException {
        String cookie = loginCookie(ADMIN_EMAIL, ADMIN_PASSWORD);
        assertThat(me(withCookie(cookie)).status()).isEqualTo(200);

        try (Connection auth = authDatabase(); PreparedStatement sql = auth.prepareStatement(
                "update user_session set revoked_at = now(), revoke_reason = 'MEMBERSHIP_REVOKED' where id = ?")) {
            sql.setObject(1, sessionIdOf(cookie));
            sql.executeUpdate();
        }

        assertThat(me(withCookie(cookie)).status()).isEqualTo(401);
    }

    @Test
    void aTokenWithAlgorithmNoneIsRefused() {
        String cookie = loginCookie(ADMIN_EMAIL, ADMIN_PASSWORD);
        String payload = cookie.split("\\.")[1];
        String unsigned = base64Url("{\"alg\":\"none\"}") + "." + payload + ".";

        assertThat(me(withCookie("__Host-session=" + unsigned)).status()).isEqualTo(401);
    }

    @Test
    void aTokenSignedWithAnotherKeyOrAlgorithmIsRefused() throws Exception {
        String cookie = loginCookie(ADMIN_EMAIL, ADMIN_PASSWORD);
        JWTClaimsSet claims = SignedJWT.parse(cookie.substring(cookie.indexOf('=') + 1)).getJWTClaimsSet();

        String otherKey = sign(JWSAlgorithm.HS256, claims, new byte[32]);
        String hs512 = sign(JWSAlgorithm.HS512, claims, new byte[64]);

        assertThat(me(withCookie("__Host-session=" + otherKey)).status()).isEqualTo(401);
        assertThat(me(withCookie("__Host-session=" + hs512)).status()).isEqualTo(401);
    }

    @Test
    void aChangedClaimBreaksTheSignature() {
        String cookie = loginCookie(ADMIN_EMAIL, ADMIN_PASSWORD);
        String[] parts = cookie.substring(cookie.indexOf('=') + 1).split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)
                .replace("\"role\":\"PLATFORM_ADMIN\"", "\"role\":\"MANAGER\"");
        String forged = parts[0] + "." + base64Url(payload) + "." + parts[2];

        assertThat(me(withCookie("__Host-session=" + forged)).status()).isEqualTo(401);
    }

    @Test
    void anExpiredTokenOrOneForAnotherAudienceIsRefusedEvenWithTheRightKey() throws Exception {
        String cookie = loginCookie(ADMIN_EMAIL, ADMIN_PASSWORD);
        JWTClaimsSet valid = SignedJWT.parse(cookie.substring(cookie.indexOf('=') + 1)).getJWTClaimsSet();
        byte[] key = Base64.getDecoder().decode(JWT_SECRET);
        Instant now = Instant.now();

        JWTClaimsSet expired = new JWTClaimsSet.Builder(valid)
                .issueTime(Date.from(now.minusSeconds(600))).expirationTime(Date.from(now.minusSeconds(120))).build();
        JWTClaimsSet otherAudience = new JWTClaimsSet.Builder(valid).audience("outra-api").build();

        assertThat(me(withCookie("__Host-session=" + sign(JWSAlgorithm.HS256, valid, key))).status())
                .as("controle: o mesmo token, assinado aqui, passa").isEqualTo(200);
        assertThat(me(withCookie("__Host-session=" + sign(JWSAlgorithm.HS256, expired, key))).status())
                .isEqualTo(401);
        assertThat(me(withCookie("__Host-session=" + sign(JWSAlgorithm.HS256, otherAudience, key))).status())
                .isEqualTo(401);
    }

    @Test
    void aSessionIdThatDoesNotExistIsRefusedEvenWithTheRightKey() throws Exception {
        String cookie = loginCookie(ADMIN_EMAIL, ADMIN_PASSWORD);
        JWTClaimsSet valid = SignedJWT.parse(cookie.substring(cookie.indexOf('=') + 1)).getJWTClaimsSet();
        JWTClaimsSet invented = new JWTClaimsSet.Builder(valid).claim("sid", UUID.randomUUID().toString()).build();

        String token = sign(JWSAlgorithm.HS256, invented, Base64.getDecoder().decode(JWT_SECRET));

        assertThat(me(withCookie("__Host-session=" + token)).status()).isEqualTo(401);
    }

    @Test
    void theTokenOnlyCountsInTheCookieNotInTheAuthorizationHeader() {
        String cookie = loginCookie(ADMIN_EMAIL, ADMIN_PASSWORD);
        String token = cookie.substring(cookie.indexOf('=') + 1);

        Reply reply = me(headers -> headers.setBearerAuth(token));

        assertThat(reply.status()).isEqualTo(401);
    }

    @Test
    void anOldCookieDoesNotGetInTheWayOfANewLogin() {
        Login session = login(ADMIN_EMAIL, ADMIN_PASSWORD);
        String cookie = session.sessionCookie();
        assertThat(call(HttpMethod.POST, "/auth/logout", null, null, session.headers()).status()).isEqualTo(204);

        Reply login = call(HttpMethod.POST, "/auth/login", null,
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(ADMIN_EMAIL, ADMIN_PASSWORD), withCookie(cookie));

        assertThat(login.status()).isEqualTo(200);
    }

    @Test
    void aBrokenCookieOnAnOpenRouteIsStill401() {
        // Um token inválido nunca é ignorado em silêncio: quem o mandou precisa saber que a Sessão acabou.
        // Numa rota de Empresa também: desde a T4.2, o TenantFilter roda depois do token (P7). Antes, ele
        // respondia 400 TENANT_REQUIRED sem o token ter sido lido.
        Reply platform = call(HttpMethod.GET, "/platform/tenants", null, null, withCookie("__Host-session=lixo"));
        Reply tenant = call(HttpMethod.GET, "/units", null, null, withCookie("__Host-session=lixo"));

        assertThat(platform.status()).isEqualTo(401);
        assertThat(tenant.status()).isEqualTo(401);
    }

    private Reply me(Consumer<HttpHeaders> headers) {
        return call(HttpMethod.GET, "/auth/me", null, null, headers);
    }

    private static UUID sessionIdOf(String cookie) {
        String payload = new String(Base64.getUrlDecoder().decode(cookie.split("\\.")[1]), StandardCharsets.UTF_8);
        return UUID.fromString(payload.replaceAll(".*\"sid\":\"([^\"]+)\".*", "$1"));
    }

    private static String revokeReason(UUID sessionId) throws SQLException {
        try (Connection auth = authDatabase();
             PreparedStatement sql = auth.prepareStatement("select revoke_reason from user_session where id = ?")) {
            sql.setObject(1, sessionId);
            try (ResultSet row = sql.executeQuery()) {
                row.next();
                return row.getString(1);
            }
        }
    }

    private static String sign(JWSAlgorithm algorithm, JWTClaimsSet claims, byte[] key) throws JOSEException {
        SignedJWT jwt = new SignedJWT(new JWSHeader(algorithm), claims);
        jwt.sign(new MACSigner(key));
        return jwt.serialize();
    }

    private static String base64Url(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
