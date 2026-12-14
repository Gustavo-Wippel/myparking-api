package com.myparking.api;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** Definir a senha pelo link, esqueci a senha e trocar a senha (T3.3; RF-04 a RF-06, RN-08, RN-12, RN-13). */
class PasswordIT extends AbstractIntegrationTest {

    private static final String OLD = "Cavalo Bateria 7 Grampo!";
    private static final String NEW = "Grampo Novo 8 Bateria?";
    private static final String ANSWER = "Se o e-mail estiver cadastrado, você receberá um link.";

    @Test
    void theInviteLinkSetsThePasswordOnlyOnce() throws Exception {
        createTenant("Senhas Ltda", "senhas", "99000111000165");
        String email = "convidado-" + UUID.randomUUID() + "@empresa.test";
        String tenantId = scalar("select id from tenant where slug = 'senhas'");
        assertThat(call(HttpMethod.POST, "/platform/tenants/" + tenantId + "/managers", null,
                "{\"name\":\"Convidado\",\"email\":\"" + email + "\"}").status()).isEqualTo(201);
        String token = tokenIn(lastMailTo(email), "/definir-senha");

        assertThat(confirm(token, "fraca").status()).as("senha fraca: o link continua valendo").isEqualTo(400);
        assertThat(confirm(token, NEW).status()).isEqualTo(204);
        Reply again = confirm(token, NEW);

        assertThat(scalar("select password_hash from app_user where email = '" + email + "'")).startsWith("{argon2}");
        assertThat(again.status()).isEqualTo(400);
        assertThat(again.body()).contains("INVALID_PASSWORD_LINK");
    }

    @Test
    void aResetEndsEverySessionAndTheNewPasswordWorks() throws Exception {
        String email = newAdmin();
        Login first = login(email, OLD);
        Login second = login(email, OLD);

        Reply asked = requestReset(email);
        String token = tokenIn(lastMailTo(email), "/redefinir-senha");
        assertThat(confirm(token, NEW).status()).isEqualTo(204);

        assertThat(asked.status()).isEqualTo(202);
        assertThat(asked.body()).contains(ANSWER);
        assertThat(me(first).status()).isEqualTo(401);
        assertThat(me(second).status()).isEqualTo(401);
        assertThat(attempt(email, OLD).status()).isEqualTo(401);
        assertThat(attempt(email, NEW).status()).isEqualTo(200);
    }

    @Test
    void anUnknownOrExpiredOrUsedLinkGetsTheSameRefusal() throws Exception {
        String email = newAdmin();
        requestReset(email);
        String token = tokenIn(lastMailTo(email), "/redefinir-senha");
        try (Connection auth = authDatabase(); PreparedStatement sql = auth.prepareStatement(
                "update password_token set created_at = now() - interval '31 minutes', "
                        + "expires_at = now() - interval '1 minute' where user_id = (select id from app_user where email = ?)")) {
            sql.setString(1, email);
            sql.executeUpdate();
        }

        Reply expired = confirm(token, NEW);
        Reply unknown = confirm("x".repeat(43), NEW);

        assertThat(expired.status()).isEqualTo(400);
        assertThat(unknown.status()).isEqualTo(400);
        assertThat(withoutRequestId(expired.body())).isEqualTo(withoutRequestId(unknown.body()));
        assertThat(attempt(email, OLD).status()).as("a senha não mudou").isEqualTo(200);
    }

    @Test
    void anUnknownEmailGetsTheSameAnswerInTheSameTimeAndNoEmail() throws Exception {
        String unknown = "ninguem-" + UUID.randomUUID() + "@empresa.test";
        String known = newAdmin();

        long start = System.nanoTime();
        Reply forUnknown = requestReset(unknown);
        long unknownMillis = (System.nanoTime() - start) / 1_000_000;
        start = System.nanoTime();
        Reply forKnown = requestReset(known);
        long knownMillis = (System.nanoTime() - start) / 1_000_000;

        assertThat(forUnknown.status()).isEqualTo(forKnown.status()).isEqualTo(202);
        assertThat(forUnknown.body()).isEqualTo(forKnown.body());
        assertThat(unknownMillis).isGreaterThanOrEqualTo(200);
        assertThat(knownMillis).isGreaterThanOrEqualTo(200);
        lastMailTo(known); // espera o e-mail que existe chegar, para a checagem abaixo valer
        assertThat(mailCountTo(unknown)).isZero();
    }

    @Test
    void theFourthRequestInAnHourSendsNothingAndAnswersTheSame() throws Exception {
        String email = newAdmin();
        for (int i = 0; i < 3; i++) {
            assertThat(requestReset(email).body()).contains(ANSWER);
        }

        Reply fourth = requestReset(email);

        assertThat(fourth.status()).isEqualTo(202);
        assertThat(fourth.body()).contains(ANSWER);
        Thread.sleep(1000); // o e-mail sai em segundo plano: dá tempo a um quarto que não deveria existir
        assertThat(mailCountTo(email)).isEqualTo(3);
    }

    @Test
    void aResetAlsoLiftsTheLoginLock() throws Exception {
        String email = newAdmin();
        for (int i = 0; i < 5; i++) {
            attempt(email, "Senha Errada 123!");
        }
        assertThat(attempt(email, OLD).status()).as("bloqueado").isEqualTo(401);

        requestReset(email);
        assertThat(confirm(tokenIn(lastMailTo(email), "/redefinir-senha"), NEW).status()).isEqualTo(204);

        assertThat(attempt(email, NEW).status()).isEqualTo(200);
    }

    @Test
    void changingThePasswordKeepsThisSessionAndEndsTheOthers() throws Exception {
        String email = newAdmin();
        Login current = login(email, OLD);
        Login other = login(email, OLD);

        Reply wrong = change(current, "Senha Errada 123!", NEW);
        Reply weak = change(current, OLD, "fraca");
        Reply changed = change(current, OLD, NEW);

        assertThat(wrong.status()).isEqualTo(400);
        assertThat(wrong.body()).contains("WRONG_CURRENT_PASSWORD");
        assertThat(weak.status()).isEqualTo(400);
        assertThat(weak.body()).contains("VALIDATION_ERROR", "newPassword");
        assertThat(changed.status()).isEqualTo(204);
        assertThat(me(current).status()).isEqualTo(200);
        assertThat(me(other).status()).isEqualTo(401);
        assertThat(attempt(email, NEW).status()).isEqualTo(200);
    }

    @Test
    void changingThePasswordNeedsASessionAndTheCsrfHeader() throws Exception {
        String email = newAdmin();
        Login session = login(email, OLD);
        String body = "{\"currentPassword\":\"%s\",\"newPassword\":\"%s\"}".formatted(OLD, NEW);

        Reply anonymous = call(HttpMethod.PUT, "/auth/password", null, body);
        Reply withoutCsrf = call(HttpMethod.PUT, "/auth/password", null, body, withCookie(session.sessionCookie()));

        assertThat(anonymous.status()).isEqualTo(401);
        assertThat(withoutCsrf.status()).isEqualTo(403);
    }

    private String newAdmin() throws SQLException {
        String email = "senha-" + UUID.randomUUID() + "@myparking.test";
        insertAdmin(email, OLD);
        return email;
    }

    private Reply requestReset(String email) {
        return call(HttpMethod.POST, "/auth/password-reset", null, "{\"email\":\"" + email + "\"}");
    }

    private Reply confirm(String token, String password) {
        return call(HttpMethod.POST, "/auth/password-reset/confirm", null,
                "{\"token\":\"%s\",\"password\":\"%s\"}".formatted(token, password));
    }

    private Reply change(Login session, String current, String next) {
        return call(HttpMethod.PUT, "/auth/password", null,
                "{\"currentPassword\":\"%s\",\"newPassword\":\"%s\"}".formatted(current, next), session.headers());
    }

    private Reply me(Login session) {
        return call(HttpMethod.GET, "/auth/me", null, null, withCookie(session.sessionCookie()));
    }

    private Reply attempt(String email, String password) {
        return call(HttpMethod.POST, "/auth/login", null,
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password));
    }

    private static String tokenIn(String mail, String path) {
        Matcher link = Pattern.compile(Pattern.quote(FRONT_URL + path) + "#token=([A-Za-z0-9_-]{43})").matcher(mail);
        assertThat(link.find()).as("o link %s no e-mail", path).isTrue();
        return link.group(1);
    }

    private static String withoutRequestId(String body) {
        return body.replaceAll("\"requestId\":\"[^\"]*\"", "");
    }

    private static String scalar(String query) throws SQLException {
        try (Connection auth = authDatabase(); PreparedStatement sql = auth.prepareStatement(query);
             ResultSet row = sql.executeQuery()) {
            row.next();
            return row.getString(1);
        }
    }
}
