package com.myparking.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Bloqueio por tentativas e tempo mínimo de resposta (T2.4; RN-03, RN-04, RN-05; ADR 0015). */
class LoginThrottleIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "Cavalo Bateria 7 Grampo!";

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void theSixthAttemptIsRefusedEvenWithTheRightPassword() throws Exception {
        String email = newAdmin();
        for (int i = 0; i < 5; i++) {
            assertThat(attempt(email, "Senha Errada 123!").status()).isEqualTo(401);
        }

        Reply right = attempt(email, PASSWORD);

        assertThat(right.status()).isEqualTo(401);
        assertThat(right.body()).contains("INVALID_CREDENTIALS").contains("E-mail ou senha incorretos.");
        assertThat(lockedUntil(email)).as("o bloqueio está no banco").isNotNull();
    }

    @Test
    void anEmailThatDoesNotExistIsCountedAndLockedToo() throws Exception {
        String email = "ninguem-" + UUID.randomUUID() + "@myparking.test";
        for (int i = 0; i < 5; i++) {
            attempt(email, "Senha Errada 123!");
        }

        assertThat(lockedUntil(email)).isNotNull();
    }

    @Test
    void aRightLoginResetsTheCount() throws Exception {
        String email = newAdmin();
        for (int i = 0; i < 4; i++) {
            attempt(email, "Senha Errada 123!");
        }

        assertThat(attempt(email, PASSWORD).status()).isEqualTo(200);
        assertThat(rowExists(email)).isFalse();
        for (int i = 0; i < 4; i++) {
            attempt(email, "Senha Errada 123!");
        }
        assertThat(attempt(email, PASSWORD).status()).as("4 + 4 falhas não somam 5 seguidas").isEqualTo(200);
    }

    @Test
    void afterTheLockExpiresTheRightPasswordWorksAgain() throws Exception {
        String email = newAdmin();
        for (int i = 0; i < 5; i++) {
            attempt(email, "Senha Errada 123!");
        }
        try (Connection auth = authDatabase(); PreparedStatement sql = auth.prepareStatement(
                "update login_failure set locked_until = now() - interval '1 second', "
                        + "last_failure_at = now() - interval '16 minutes' where email_hash = ?")) {
            sql.setBytes(1, sha256(email));
            sql.executeUpdate();
        }

        assertThat(attempt(email, PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void theTableNeverHoldsAnEmailInPlainText() throws Exception {
        String email = "texto-" + UUID.randomUUID() + "@myparking.test";
        attempt(email, "Senha Errada 123!");

        try (Connection auth = authDatabase(); Statement sql = auth.createStatement();
             ResultSet rows = sql.executeQuery("select count(*) from login_failure "
                     + "where position(convert_to('@', 'UTF8') in email_hash) > 0 and octet_length(email_hash) <> 32")) {
            rows.next();
            assertThat(rows.getLong(1)).isZero();
        }
        assertThat(rowExists(email)).as("a linha é achada pelo hash").isTrue();
    }

    @Test
    void anUnknownEmailAndAWrongPasswordTakeTheSameTime() throws Exception {
        String email = newAdmin();
        attempt(email, PASSWORD); // aquece: o primeiro hash da JVM é mais lento
        List<Long> wrongPassword = new ArrayList<>();
        List<Long> unknownEmail = new ArrayList<>();
        for (int i = 0; i < 4; i++) { // 4: a quinta falha bloquearia o e-mail
            wrongPassword.add(timed(email, "Senha Errada 123!"));
            unknownEmail.add(timed("ninguem-" + UUID.randomUUID() + "@myparking.test", "Senha Errada 123!"));
        }

        assertThat(wrongPassword).allSatisfy(millis -> assertThat(millis).isGreaterThanOrEqualTo(200));
        assertThat(unknownEmail).allSatisfy(millis -> assertThat(millis).isGreaterThanOrEqualTo(200));
        double difference = Math.abs(average(wrongPassword) - average(unknownEmail));
        assertThat(difference).as("diferença média em ms").isLessThan(50);
    }

    /** Um Admin novo para cada teste: o bloqueio de um não pode atrapalhar o login dos outros testes. */
    private String newAdmin() throws SQLException {
        String email = "bloqueio-" + UUID.randomUUID() + "@myparking.test";
        try (Connection auth = authDatabase(); PreparedStatement sql = auth.prepareStatement(
                "insert into app_user (id, email, password_hash, platform_admin, version, created_at, updated_at) "
                        + "values (gen_random_uuid(), ?, ?, true, 0, now(), now())")) {
            sql.setString(1, email);
            sql.setString(2, passwordEncoder.encode(PASSWORD));
            sql.executeUpdate();
        }
        return email;
    }

    private Reply attempt(String email, String password) {
        return call(HttpMethod.POST, "/auth/login", null,
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password));
    }

    private long timed(String email, String password) {
        long start = System.nanoTime();
        assertThat(attempt(email, password).status()).isEqualTo(401);
        return (System.nanoTime() - start) / 1_000_000;
    }

    private static double average(List<Long> values) {
        return values.stream().mapToLong(Long::longValue).average().orElseThrow();
    }

    private static Object lockedUntil(String email) throws Exception {
        try (Connection auth = authDatabase(); PreparedStatement sql = auth.prepareStatement(
                "select locked_until from login_failure where email_hash = ?")) {
            sql.setBytes(1, sha256(email));
            try (ResultSet row = sql.executeQuery()) {
                return row.next() ? row.getObject(1) : null;
            }
        }
    }

    private static boolean rowExists(String email) throws Exception {
        try (Connection auth = authDatabase(); PreparedStatement sql = auth.prepareStatement(
                "select 1 from login_failure where email_hash = ?")) {
            sql.setBytes(1, sha256(email));
            try (ResultSet row = sql.executeQuery()) {
                return row.next();
            }
        }
    }

    private static byte[] sha256(String email) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(email.getBytes(StandardCharsets.UTF_8));
    }
}
