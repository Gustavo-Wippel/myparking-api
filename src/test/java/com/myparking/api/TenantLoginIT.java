package com.myparking.api;

import com.myparking.api.shared.security.SessionCookie;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * O login numa Empresa (T4.1; RF-01, RN-03, RN-06, RN-16): direto com uma opção, com tíquete com várias,
 * a Empresa suspensa só para quem acertou a senha, e o novo login encerrando a Sessão anterior.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TenantLoginIT extends AbstractIntegrationTest {

    private static final String A = "entrada-a";
    private static final String B = "entrada-b";
    private static final String C = "entrada-c";
    private static final String SUSPENDED = "entrada-suspensa";
    private static final String PASSWORD = "Senha De Teste 2026!";

    @BeforeAll
    void createTheTenants() throws SQLException {
        createTenant("Entrada A", A, "12312312000110");
        createTenant("Entrada B", B, "23423423000110");
        createTenant("Entrada C", C, "34534534000110");
        createTenant("Entrada Suspensa", SUSPENDED, "45645645000110");
    }

    @Test
    void theManagerInvitedByTheAdminLogsStraightIntoTheTenant() throws SQLException {
        String email = "gestor-" + UUID.randomUUID() + "@entrada.test";
        Reply registered = call(HttpMethod.POST, "/platform/tenants/" + tenantId(A) + "/managers", null,
                "{\"name\":\"Gestora da Entrada\",\"email\":\"" + email + "\"}");
        assertThat(registered.status()).isEqualTo(201);
        Matcher link = Pattern.compile("#token=([A-Za-z0-9_-]{43})").matcher(lastMailTo(email));
        assertThat(link.find()).isTrue();
        assertThat(call(HttpMethod.POST, "/auth/password-reset/confirm", null,
                "{\"token\":\"%s\",\"password\":\"%s\"}".formatted(link.group(1), PASSWORD)).status()).isEqualTo(204);

        Reply reply = attempt(email, PASSWORD);

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body()).contains("\"role\":\"MANAGER\"", "\"tenant\":\"" + A + "\"")
                .contains("\"name\":\"Gestora da Entrada\"", "\"tenantName\":\"Entrada A\"", "\"platformAdmin\":false")
                .doesNotContain("ticket");
        assertThat(call(HttpMethod.GET, "/auth/me", null, null, withCookie(loginOf(reply).sessionCookie())).body())
                .as("o /auth/me lê os mesmos nomes nos dois bancos (plano 004, T1.1)")
                .contains("\"name\":\"Gestora da Entrada\"", "\"tenantName\":\"Entrada A\"");
        String payload = payloadOf(loginOf(reply).sessionCookie());
        assertThat(payload).contains("\"tenant\":\"" + A + "\"", "\"role\":\"MANAGER\"").doesNotContain(email);
        assertThat(sessionTenant(payload)).isEqualTo(tenantId(A));
    }

    @Test
    void theAdminChoosesBetweenThePlatformAndTheActiveTenants() throws SQLException {
        String admin = "admin-" + UUID.randomUUID() + "@myparking.test";
        String adminId = insertAdmin(admin, PASSWORD);
        suspend(SUSPENDED);

        Reply choice = attempt(admin, PASSWORD);

        assertThat(choice.status()).isEqualTo(200);
        assertThat(choice.body()).contains("\"platform\":true", "{\"slug\":\"" + A + "\",\"name\":\"Entrada A\"}",
                "\"slug\":\"" + B + "\"").doesNotContain(SUSPENDED);
        assertThat(choice.headers().getOrEmpty(HttpHeaders.SET_COOKIE))
                .noneMatch(cookie -> cookie.startsWith(SessionCookie.NAME));

        Reply inTenant = chooseTenant(ticketOf(choice), A);
        assertThat(inTenant.status()).isEqualTo(200);
        assertThat(inTenant.body()).contains("\"role\":\"MANAGER\"", "\"tenant\":\"" + A + "\"",
                "\"name\":\"Admin da plataforma\"", "\"tenantName\":\"Entrada A\"", "\"platformAdmin\":true");
        assertThat(tenantUser(A, adminId)).as("o cadastro do Admin, criado na primeira entrada (RN-16)")
                .isEqualTo("Admin da plataforma|MANAGER|true|true");

        Reply platform = chooseTenant(ticketOf(attempt(admin, PASSWORD)), null);
        assertThat(platform.status()).isEqualTo(200);
        assertThat(platform.body()).contains("\"role\":\"PLATFORM_ADMIN\"", "\"name\":\"Admin da plataforma\"", "\"platformAdmin\":true")
                .doesNotContain("\"tenant\"", "tenantName");
    }

    @Test
    void aConsultantWithTwoTenantsChoosesOnlyAmongThemAndTheTicketServesOnce() throws SQLException {
        String email = insertMember("CONSULTANT", A, B);

        Reply choice = attempt(email, PASSWORD);
        assertThat(choice.body()).contains("\"platform\":false", "\"slug\":\"" + A + "\"", "\"slug\":\"" + B + "\"")
                .doesNotContain("\"slug\":\"" + C + "\"");
        String ticket = ticketOf(choice);

        // Recusas não gastam o tíquete: a Plataforma (não é Admin), uma Empresa alheia e uma inexistente.
        assertThat(chooseTenant(ticket, null).status()).isEqualTo(403);
        Reply foreign = chooseTenant(ticket, C);
        Reply unknown = chooseTenant(ticket, "nao-existe");
        assertThat(foreign.status()).isEqualTo(403);
        assertThat(withoutRequestId(unknown.body())).isEqualTo(withoutRequestId(foreign.body()));

        Reply opened = chooseTenant(ticket, B);
        assertThat(opened.status()).isEqualTo(200);
        assertThat(opened.body()).contains("\"role\":\"CONSULTANT\"", "\"tenant\":\"" + B + "\"");

        Reply reused = chooseTenant(ticket, A);
        assertThat(reused.status()).isEqualTo(401);
        assertThat(reused.body()).contains("INVALID_LOGIN_TICKET");
    }

    @Test
    void anExpiredOrInventedTicketIsRefusedTheSameWay() throws Exception {
        String email = insertMember("CONSULTANT", A, B);
        String ticket = ticketOf(attempt(email, PASSWORD));
        try (Connection auth = authDatabase(); PreparedStatement sql = auth.prepareStatement(
                "update login_ticket set created_at = now() - interval '3 minutes', "
                        + "expires_at = now() - interval '1 minute' where ticket_hash = ?")) {
            sql.setBytes(1, MessageDigest.getInstance("SHA-256").digest(ticket.getBytes(StandardCharsets.UTF_8)));
            assertThat(sql.executeUpdate()).as("só o hash do tíquete está no banco").isEqualTo(1);
        }

        Reply expired = chooseTenant(ticket, A);
        Reply invented = chooseTenant("A".repeat(43), A);

        assertThat(expired.status()).isEqualTo(401);
        assertThat(expired.body()).contains("INVALID_LOGIN_TICKET");
        assertThat(withoutRequestId(invented.body())).isEqualTo(withoutRequestId(expired.body()));
    }

    @Test
    void aSuspendedTenantIsRevealedOnlyToTheRightPassword() throws SQLException {
        String email = insertMember("OPERATOR", SUSPENDED);
        suspend(SUSPENDED);

        Reply wrong = attempt(email, PASSWORD + "x");
        Reply right = attempt(email, PASSWORD);

        assertThat(wrong.status()).isEqualTo(401);
        assertThat(wrong.body()).contains("INVALID_CREDENTIALS");
        assertThat(right.status()).isEqualTo(403);
        assertThat(right.body()).contains("TENANT_SUSPENDED");
        assertThat(right.headers().getOrEmpty(HttpHeaders.SET_COOKIE))
                .noneMatch(cookie -> cookie.startsWith(SessionCookie.NAME));
    }

    @Test
    void aNewLoginInTheSameBrowserEndsThePreviousSession() throws SQLException {
        String email = insertMember("OPERATOR", A);
        String first = loginOf(attempt(email, PASSWORD)).sessionCookie();

        Reply again = call(HttpMethod.POST, "/auth/login", null,
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, PASSWORD), withCookie(first));
        String second = loginOf(again).sessionCookie();

        assertThat(me(first).status()).as("a Sessão do cookie anterior").isEqualTo(401);
        assertThat(me(second).status()).isEqualTo(200);
        assertThat(revokeReason(payloadOf(first))).isEqualTo("NEW_LOGIN");
    }

    @Test
    void aMembershipWithoutAnActiveProfileInTheTenantDoesNotGetIn() throws SQLException {
        String email = insertMember("OPERATOR", A);
        try (Connection tenant = tenantDatabase(A); PreparedStatement sql = tenant.prepareStatement(
                "update tenant_user set active = false where email = ?")) {
            sql.setString(1, email);
            sql.executeUpdate();
        }

        Reply reply = attempt(email, PASSWORD);

        assertThat(reply.status()).isEqualTo(401);
        assertThat(reply.body()).contains("INVALID_CREDENTIALS");
    }

    /**
     * Um Usuário com senha, Vínculo e cadastro ativo nas Empresas dadas, gravado direto nos bancos (o
     * cadastro pela API para Operador e Consultor chega na T5.1).
     */
    private String insertMember(String role, String... slugs) throws SQLException {
        String email = role.toLowerCase() + "-" + UUID.randomUUID() + "@entrada.test";
        String id = insertAdmin(email, PASSWORD); // grava Usuário e senha; o Perfil de Admin sai logo abaixo
        try (Connection auth = authDatabase()) {
            try (PreparedStatement sql = auth.prepareStatement(
                    "update app_user set platform_admin = false where id = ?::uuid")) {
                sql.setString(1, id);
                sql.executeUpdate();
            }
            for (String slug : slugs) {
                try (PreparedStatement sql = auth.prepareStatement(
                        "insert into membership (user_id, tenant_id, consultant, created_at) values (?::uuid, ?::uuid, ?, now())")) {
                    sql.setString(1, id);
                    sql.setString(2, tenantId(slug));
                    sql.setBoolean(3, role.equals("CONSULTANT"));
                    sql.executeUpdate();
                }
                try (Connection tenant = tenantDatabase(slug); PreparedStatement sql = tenant.prepareStatement(
                        "insert into tenant_user (id, name, email, role, active, platform_admin, version, "
                                + "created_at, updated_at) values (?::uuid, 'Membro', ?, ?, true, false, 0, now(), now())")) {
                    sql.setString(1, id);
                    sql.setString(2, email);
                    sql.setString(3, role);
                    sql.executeUpdate();
                }
            }
        }
        return email;
    }

    private void suspend(String slug) throws SQLException {
        Reply reply = call(HttpMethod.POST, "/platform/tenants/" + tenantId(slug) + "/suspend", null,
                "{\"reason\":\"Teste do login\"}");
        assertThat(reply.status()).isIn(200, 409); // 409: outro teste já suspendeu
    }

    private Reply attempt(String email, String password) {
        return call(HttpMethod.POST, "/auth/login", null,
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password));
    }

    private Reply me(String cookie) {
        return call(HttpMethod.GET, "/auth/me", null, null, withCookie(cookie));
    }

    private static String payloadOf(String cookie) {
        String token = cookie.substring(cookie.indexOf('=') + 1);
        return new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
    }

    private static String sessionTenant(String payload) throws SQLException {
        return sessionColumn(payload, "tenant_id");
    }

    private static String revokeReason(String payload) throws SQLException {
        return sessionColumn(payload, "revoke_reason");
    }

    private static String sessionColumn(String payload, String column) throws SQLException {
        String sessionId = payload.replaceAll(".*\"sid\":\"([^\"]+)\".*", "$1");
        try (Connection auth = authDatabase(); PreparedStatement sql = auth.prepareStatement(
                "select " + column + " from user_session where id = ?::uuid")) {
            sql.setString(1, sessionId);
            try (ResultSet row = sql.executeQuery()) {
                assertThat(row.next()).isTrue();
                return row.getString(1);
            }
        }
    }

    /** {@code nome|perfil|ativo|platform_admin} no banco da Empresa. */
    private String tenantUser(String slug, String id) throws SQLException {
        try (Connection tenant = tenantDatabase(slug); PreparedStatement sql = tenant.prepareStatement(
                "select name, role, active, platform_admin from tenant_user where id = ?::uuid")) {
            sql.setString(1, id);
            try (ResultSet row = sql.executeQuery()) {
                assertThat(row.next()).isTrue();
                return row.getString(1) + "|" + row.getString(2) + "|" + row.getBoolean(3) + "|" + row.getBoolean(4);
            }
        }
    }

    private static String tenantId(String slug) throws SQLException {
        try (Connection auth = authDatabase();
             PreparedStatement sql = auth.prepareStatement("select id from tenant where slug = ?")) {
            sql.setString(1, slug);
            try (ResultSet row = sql.executeQuery()) {
                assertThat(row.next()).isTrue();
                return row.getString(1);
            }
        }
    }

    private static String withoutRequestId(String body) {
        return body.replaceAll("\"requestId\":\"[^\"]*\",?", "");
    }
}
