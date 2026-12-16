package com.myparking.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpMethod;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Mudar o Perfil e revogar o Vínculo (T5.2; RF-09; RN-02, RN-08, RN-09, RN-10, RN-16, RN-19): as Sessões
 * caem na próxima requisição, e uma queda entre os dois bancos nunca deixa acesso a mais.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TeamChangesIT extends AbstractIntegrationTest {

    private static final String A = "mudancas-a";
    private static final String B = "mudancas-b";
    private static final String PASSWORD = "Senha Das Mudancas 2026!";
    private static final Pattern LINK = Pattern.compile("#token=([A-Za-z0-9_-]{43})");

    @BeforeAll
    void createTheTenants() {
        createTenant("Mudanças A", A, "13513513000148");
        createTenant("Mudanças B", B, "24624624000148");
    }

    @Test
    void aPromotedOperatorLosesTheSessionAndComesBackWithTheNewRole() throws SQLException {
        String email = member(A, "OPERATOR");
        Login before = login(email, PASSWORD);
        String id = idOf(email);

        Reply reply = changeRole(A, id, "CONSULTANT");

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body()).contains("\"role\":\"CONSULTANT\"");
        assertThat(me(before).status()).as("a Sessão do Perfil antigo").isEqualTo(401);
        assertThat(me(login(email, PASSWORD)).body()).contains("\"role\":\"CONSULTANT\"");
        assertThat(consultantFlag(id, A)).isTrue();
        assertThat(revokeReason(id)).isEqualTo("ROLE_CHANGED");
    }

    @Test
    void aRevokedOperatorGets401OnTheNextRequestAndCannotLogInAnymore() throws SQLException {
        String email = member(A, "OPERATOR");
        Login session = login(email, PASSWORD);
        String id = idOf(email);

        assertThat(call(HttpMethod.DELETE, "/users/" + id + "/membership", A, null).status()).isEqualTo(204);

        assertThat(me(session).status()).isEqualTo(401);
        Reply login = call(HttpMethod.POST, "/auth/login", null,
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, PASSWORD));
        assertThat(login.status()).isEqualTo(401);
        assertThat(login.body()).contains("INVALID_CREDENTIALS");
        assertThat(call(HttpMethod.GET, "/users", A, null).body())
                .as("o cadastro fica, desligado").contains("\"id\":\"" + id + "\"", "\"active\":false");
        assertThat(call(HttpMethod.DELETE, "/users/" + id + "/membership", A, null).status())
                .as("revogar de novo").isEqualTo(404);
    }

    @Test
    void aConsultantWithAnotherTenantCannotBecomeOperator() throws SQLException {
        String email = member(A, "CONSULTANT");
        assertThat(register(B, email, "CONSULTANT").status()).isEqualTo(201);

        Reply reply = changeRole(A, idOf(email), "OPERATOR");

        assertThat(reply.status()).isEqualTo(409);
        assertThat(reply.body()).contains("ROLE_CHANGE_CONFLICT");
    }

    @Test
    void theManagerDoesNotTouchManagersNorTheAdminButTheAdminDoes() throws SQLException {
        String otherManager = "outro-gestor-" + UUID.randomUUID() + "@mudancas.test";
        Reply registered = call(HttpMethod.POST, "/platform/tenants/" + tenantIdOf(A) + "/managers", null,
                "{\"name\":\"Outro Gestor\",\"email\":\"%s\"}".formatted(otherManager));
        String managerId = registered.body().replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
        String operatorId = idOf(member(A, "OPERATOR"));
        Login adminInA = login(ADMIN_EMAIL, ADMIN_PASSWORD, A);
        String adminId = idOf(ADMIN_EMAIL);

        assertThat(changeRole(A, managerId, "OPERATOR").status()).isEqualTo(403);
        assertThat(call(HttpMethod.DELETE, "/users/" + managerId + "/membership", A, null).status()).isEqualTo(403);
        assertThat(changeRole(A, operatorId, "MANAGER").status()).as("promover a Gestor").isEqualTo(403);
        assertThat(call(HttpMethod.DELETE, "/users/" + adminId + "/membership", A, null).status())
                .as("o cadastro do Admin (RN-16)").isEqualTo(403);

        Reply byAdmin = call(HttpMethod.PUT, "/users/" + managerId + "/role", null, "{\"role\":\"OPERATOR\"}",
                adminInA.headers());
        assertThat(byAdmin.status()).isEqualTo(200);
        assertThat(byAdmin.body()).contains("\"role\":\"OPERATOR\"");
    }

    /**
     * A queda no meio da mudança de Perfil (RN-19): o autenticador já encerrou as Sessões, e o banco da
     * Empresa recusa a mudança (um gatilho faz o papel da queda). Nenhuma Sessão fica com o Perfil antigo, e
     * a marca de Consultor (o lado permissivo) não foi posta. Repetir o pedido termina a mudança.
     */
    @Test
    void aFailureBetweenTheDatabasesLeavesNoSessionWithTheOldRole() throws SQLException {
        String email = member(A, "OPERATOR");
        Login before = login(email, PASSWORD);
        String id = idOf(email);
        failTenantUserUpdates(true);
        Reply failed;
        try {
            failed = changeRole(A, id, "CONSULTANT");
        } finally {
            failTenantUserUpdates(false);
        }

        assertThat(failed.status()).isEqualTo(500);
        assertThat(me(before).status()).as("a Sessão do Perfil antigo caiu").isEqualTo(401);
        assertThat(consultantFlag(id, A)).as("a marca não foi posta antes da Empresa").isFalse();

        assertThat(changeRole(A, id, "CONSULTANT").status()).as("repetir termina").isEqualTo(200);
        assertThat(me(login(email, PASSWORD)).body()).contains("\"role\":\"CONSULTANT\"");
        assertThat(consultantFlag(id, A)).isTrue();
    }

    /** A queda no meio da revogação: o Usuário já não entra; repetir o pedido desliga o cadastro. */
    @Test
    void aFailureInTheMiddleOfARevocationIsFinishedByTheNextAttempt() throws SQLException {
        String email = member(A, "OPERATOR");
        Login session = login(email, PASSWORD);
        String id = idOf(email);
        failTenantUserUpdates(true);
        Reply failed;
        try {
            failed = call(HttpMethod.DELETE, "/users/" + id + "/membership", A, null);
        } finally {
            failTenantUserUpdates(false);
        }

        assertThat(failed.status()).isEqualTo(500);
        assertThat(me(session).status()).isEqualTo(401);
        assertThat(call(HttpMethod.POST, "/auth/login", null,
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, PASSWORD)).status()).isEqualTo(401);

        assertThat(call(HttpMethod.DELETE, "/users/" + id + "/membership", A, null).status()).isEqualTo(204);
        assertThat(call(HttpMethod.GET, "/users", A, null).body()).contains("\"id\":\"" + id + "\"",
                "\"active\":false");
    }

    /** Um Usuário com senha e Vínculo na Empresa: cadastrado pelo Gestor, com o Convite aceito. */
    private String member(String tenant, String role) {
        String email = role.toLowerCase() + "-" + UUID.randomUUID() + "@mudancas.test";
        assertThat(register(tenant, email, role).status()).isEqualTo(201);
        Matcher link = LINK.matcher(lastMailTo(email));
        assertThat(link.find()).isTrue();
        assertThat(call(HttpMethod.POST, "/auth/password-reset/confirm", null,
                "{\"token\":\"%s\",\"password\":\"%s\"}".formatted(link.group(1), PASSWORD)).status()).isEqualTo(204);
        return email;
    }

    private Reply register(String tenant, String email, String role) {
        return call(HttpMethod.POST, "/users", tenant,
                "{\"name\":\"Membro\",\"email\":\"%s\",\"role\":\"%s\"}".formatted(email, role));
    }

    private Reply changeRole(String tenant, String id, String role) {
        return call(HttpMethod.PUT, "/users/" + id + "/role", tenant, "{\"role\":\"%s\"}".formatted(role));
    }

    private Reply me(Login session) {
        return call(HttpMethod.GET, "/auth/me", null, null, withCookie(session.sessionCookie()));
    }

    /** Um gatilho no banco da Empresa que recusa mudar o cadastro: a "queda" entre os dois bancos. */
    private void failTenantUserUpdates(boolean fail) throws SQLException {
        try (Connection tenant = tenantDatabaseAsSuperuser(A); Statement sql = tenant.createStatement()) {
            if (fail) {
                sql.execute("""
                        create or replace function test_fail_tenant_user() returns trigger language plpgsql as $$
                        begin raise exception 'queda simulada'; end $$""");
                sql.execute("create trigger test_fail_tenant_user before update on tenant_user "
                        + "for each row execute function test_fail_tenant_user()");
            } else {
                sql.execute("drop trigger if exists test_fail_tenant_user on tenant_user");
                sql.execute("drop function if exists test_fail_tenant_user()");
            }
        }
    }

    private static String idOf(String email) throws SQLException {
        return authValue("select id from app_user where email = ?", email);
    }

    private static boolean consultantFlag(String userId, String slug) throws SQLException {
        return Boolean.parseBoolean(authValue("select m.consultant::text from membership m join tenant t "
                + "on t.id = m.tenant_id where m.user_id = ?::uuid and t.slug = '" + slug + "'", userId));
    }

    private static String revokeReason(String userId) throws SQLException {
        return authValue("select revoke_reason from user_session where user_id = ?::uuid "
                + "and revoke_reason is not null order by revoked_at desc limit 1", userId);
    }

    private static String authValue(String query, String parameter) throws SQLException {
        try (Connection auth = authDatabase(); PreparedStatement sql = auth.prepareStatement(query)) {
            sql.setString(1, parameter);
            try (ResultSet row = sql.executeQuery()) {
                assertThat(row.next()).as(query).isTrue();
                return row.getString(1);
            }
        }
    }
}
