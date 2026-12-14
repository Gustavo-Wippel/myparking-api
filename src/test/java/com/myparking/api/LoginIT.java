package com.myparking.api;

import com.myparking.api.shared.security.SessionCookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** O login do Admin (T2.1; RF-01, RN-03, RN-07; ADRs 0011, 0012 e 0015). O login numa Empresa: {@link TenantLoginIT}. */
class LoginIT extends AbstractIntegrationTest {

    @Test
    void theAdminLogsInAndGetsTheTokenOnlyInAnHttpOnlyCookie() throws SQLException {
        Reply first = attempt(ADMIN_EMAIL, ADMIN_PASSWORD);
        assertThat(first.status()).isEqualTo(200);
        // Com Empresas ACTIVE (as de outras classes de teste), o Admin escolhe a "Plataforma" (T4.1).
        Reply reply = first.body().contains("\"ticket\"") ? chooseTenant(ticketOf(first), null) : first;

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body()).contains("\"role\":\"PLATFORM_ADMIN\"").contains("\"email\":\"" + ADMIN_EMAIL + "\"")
                .doesNotContain("\"tenant\"").doesNotContain("eyJ");

        String setCookie = reply.headers().get(HttpHeaders.SET_COOKIE).stream()
                .filter(cookie -> cookie.startsWith(SessionCookie.NAME)).findFirst().orElseThrow();
        // Max-Age = o que falta até o fim da Sessão (4 h), contado na hora da resposta: o tempo mínimo de
        // resposta (T2.4) pode fazer o relógio virar um segundo entre a criação da Sessão e o cookie.
        assertThat(setCookie).startsWith(SessionCookie.NAME + "=eyJ")
                .contains("Path=/").containsPattern("Max-Age=143(9[0-9])|Max-Age=14400").contains("Secure").contains("HttpOnly")
                .contains("SameSite=Strict").doesNotContain("Domain");

        String payload = new String(Base64.getUrlDecoder().decode(tokenOf(reply).split("\\.")[1]),
                StandardCharsets.UTF_8);
        assertThat(payload).doesNotContain(ADMIN_EMAIL).doesNotContain("password");
        String sessionId = payload.replaceAll(".*\"sid\":\"([^\"]+)\".*", "$1");

        try (Connection auth = authDatabase();
             PreparedStatement sql = auth.prepareStatement(
                     "select expires_at - created_at, revoked_at from user_session where id = ?")) {
            sql.setObject(1, UUID.fromString(sessionId));
            try (ResultSet row = sql.executeQuery()) {
                assertThat(row.next()).as("a Sessão do token está no banco").isTrue();
                assertThat(row.getString(1)).isEqualTo("04:00:00");
                assertThat(row.getObject(2)).isNull();
            }
        }
    }

    @Test
    void theEmailIsAcceptedInAnyCase() {
        assertThat(attempt("  " + ADMIN_EMAIL.toUpperCase() + " ", ADMIN_PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void aWrongPasswordAndAnUnknownEmailGetTheSameAnswer() {
        Reply wrongPassword = attempt(ADMIN_EMAIL, ADMIN_PASSWORD + "x");
        Reply unknownEmail = attempt("ninguem@myparking.test", ADMIN_PASSWORD);

        assertThat(wrongPassword.status()).isEqualTo(401);
        assertThat(wrongPassword.body()).contains("\"code\":\"INVALID_CREDENTIALS\"")
                .contains("E-mail ou senha incorretos.");
        assertThat(unknownEmail.status()).isEqualTo(401);
        assertThat(withoutRequestId(unknownEmail.body())).isEqualTo(withoutRequestId(wrongPassword.body()));
        assertThat(wrongPassword.headers().getOrEmpty(HttpHeaders.SET_COOKIE))
                .noneMatch(cookie -> cookie.startsWith(SessionCookie.NAME));
    }

    @Test
    void aUserWhoseInvitationWasNotAcceptedCannotLogIn() throws SQLException {
        String email = "convidado-" + UUID.randomUUID() + "@myparking.test";
        try (Connection auth = authDatabase(); Statement sql = auth.createStatement()) {
            sql.executeUpdate("insert into app_user (id, email, version, created_at, updated_at) "
                    + "values (gen_random_uuid(), '" + email + "', 0, now(), now())");
        }

        Reply reply = attempt(email, "");
        Reply withSomePassword = attempt(email, "Qualquer Senha 123!");

        assertThat(reply.status()).isEqualTo(400); // senha em branco: validação, não login
        assertThat(withSomePassword.status()).isEqualTo(401);
        assertThat(withSomePassword.body()).contains("INVALID_CREDENTIALS");
    }

    @Test
    void missingFieldsAreAValidationErrorThatSaysNothingAboutTheEmail() {
        Reply reply = call(HttpMethod.POST, "/auth/login", null, "{\"email\":\"\"}");

        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.body()).contains("VALIDATION_ERROR").contains("\"field\":\"email\"")
                .contains("\"field\":\"password\"");
    }

    private Reply attempt(String email, String password) {
        return call(HttpMethod.POST, "/auth/login", null,
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password));
    }

    private static String tokenOf(Reply reply) {
        String setCookie = reply.headers().get(HttpHeaders.SET_COOKIE).stream()
                .filter(cookie -> cookie.startsWith(SessionCookie.NAME)).findFirst().orElseThrow();
        return setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'));
    }

    private static String withoutRequestId(String body) {
        return body.replaceAll("\"requestId\":\"[^\"]*\",?", "");
    }
}
