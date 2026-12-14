package com.myparking.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * O Admin cadastra o primeiro Gestor, que recebe o Convite (T3.2; RF-07, RN-11, RN-12, RN-19; ADR 0013,
 * ADR 0015).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class ManagerRegistrationIT extends AbstractIntegrationTest {

    private static final String SLUG = "gestores";
    private static final Pattern INVITE_LINK =
            Pattern.compile(Pattern.quote(FRONT_URL) + "/definir-senha#token=([A-Za-z0-9_-]{43})");

    private String tenantId;

    @BeforeAll
    void createTheTenant() throws SQLException {
        createTenant("Gestores Ltda", SLUG, "77888999000181");
        tenantId = tenantId(SLUG);
    }

    @Test
    void theManagerIsInBothDatabasesAndTheInviteArrives() throws Exception {
        String email = "gestor-" + UUID.randomUUID() + "@empresa.test";

        Reply reply = register("  Maria Gestora ", email.toUpperCase());

        assertThat(reply.status()).isEqualTo(201);
        assertThat(reply.body()).contains("\"name\":\"Maria Gestora\"", "\"email\":\"" + email + "\"",
                "\"role\":\"MANAGER\"");
        String id = reply.body().replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
        assertThat(tenantUser(email)).isEqualTo(id + "|Maria Gestora|MANAGER|true");
        assertThat(authUser(email)).as("Usuário sem senha, com Vínculo").isEqualTo(id + "|null|1");

        String mail = lastMailTo(email);
        assertThat(mail).contains("Maria Gestora", "Gestores Ltda", "como Gestor", "24 horas");
        Matcher link = INVITE_LINK.matcher(mail);
        assertThat(link.find()).as("o link do Convite no e-mail").isTrue();
        assertThat(inviteFor(id)).as("só o hash do token está no banco").isEqualTo(sha256(link.group(1)));
    }

    /**
     * A falha no meio (RN-19): o banco da Empresa grava, o autenticador recusa. Um gatilho no autenticador,
     * criado só para este teste, faz o papel da queda.
     */
    @Test
    void aFailureBetweenTheTwoDatabasesIsHealedByTheNextAttempt() throws Exception {
        String email = "falha-" + UUID.randomUUID() + "@empresa.test";
        try (Connection owner = authOwner(); Statement sql = owner.createStatement()) {
            sql.execute("""
                    create function test_fail_app_user() returns trigger language plpgsql as $$
                    begin
                        if new.email like 'falha-%' then raise exception 'queda simulada'; end if;
                        return new;
                    end $$""");
            sql.execute("create trigger test_fail_app_user before insert on app_user "
                    + "for each row execute function test_fail_app_user()");
        }
        Reply failed;
        try {
            failed = register("João Primeira Tentativa", email);
        } finally {
            try (Connection owner = authOwner(); Statement sql = owner.createStatement()) {
                sql.execute("drop trigger test_fail_app_user on app_user");
                sql.execute("drop function test_fail_app_user()");
            }
        }
        assertThat(failed.status()).isEqualTo(500);
        String leftover = tenantUser(email);
        assertThat(leftover).as("sobrou o cadastro na Empresa").startsWith("").contains("|MANAGER|");
        assertThat(authUser(email)).as("e nada no autenticador").isNull();

        Reply retried = register("João Segunda Tentativa", email);

        assertThat(retried.status()).isEqualTo(201);
        String id = leftover.substring(0, leftover.indexOf('|'));
        assertThat(retried.body()).contains("\"id\":\"" + id + "\"");
        assertThat(tenantUser(email)).isEqualTo(id + "|João Segunda Tentativa|MANAGER|true");
        assertThat(countTenantUsers(email)).isEqualTo(1);
        assertThat(authUser(email)).isEqualTo(id + "|null|1");
        assertThat(lastMailTo(email)).contains("João Segunda Tentativa");
    }

    @Test
    void anEmailAlreadyInUseGetsAPlain500WithoutAnErrorInTheLog(CapturedOutput output) {
        String email = "repetido-" + UUID.randomUUID() + "@empresa.test";
        assertThat(register("Primeiro", email).status()).isEqualTo(201);
        int logStart = output.getAll().length();

        Reply again = register("Segundo", email);
        Reply admin = register("Admin Disfarçado", ADMIN_EMAIL);

        for (Reply reply : new Reply[]{again, admin}) {
            assertThat(reply.status()).isEqualTo(500);
            assertThat(reply.body()).contains("INTERNAL_ERROR", "Erro interno inesperado")
                    .doesNotContain("e-mail", "Usuário");
        }
        String log = output.getAll().substring(logStart);
        assertThat(log).contains("conflito respondido como erro interno").doesNotContain(" ERROR ")
                .doesNotContain("\tat com.myparking").doesNotContain(email);
    }

    @Test
    void aSuspendedTenantDoesNotReceiveAManager() throws SQLException {
        createTenant("Gestores Suspensa", "gestores-suspensa", "88999000000198");
        String id = tenantId("gestores-suspensa");
        assertThat(call(HttpMethod.POST, "/platform/tenants/" + id + "/suspend", null,
                "{\"reason\":\"Teste do cadastro de Gestor\"}").status()).isEqualTo(200);

        Reply reply = call(HttpMethod.POST, "/platform/tenants/" + id + "/managers", null,
                "{\"name\":\"Ninguém\",\"email\":\"ninguem-" + UUID.randomUUID() + "@empresa.test\"}");

        assertThat(reply.status()).isEqualTo(409);
        assertThat(reply.body()).contains("TENANT_STATUS_CONFLICT");
    }

    @Test
    void anInvalidEmailIsRefused() {
        Reply reply = register("Sem E-mail", "nao-e-email");

        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.body()).contains("VALIDATION_ERROR", "email");
    }

    @Test
    void onlyTheAdminRegistersManagers() {
        Reply reply = call(HttpMethod.POST, "/platform/tenants/" + tenantId + "/managers", null,
                "{\"name\":\"X\",\"email\":\"x@empresa.test\"}", headers -> {
                });

        assertThat(reply.status()).isEqualTo(401);
    }

    private Reply register(String name, String email) {
        return call(HttpMethod.POST, "/platform/tenants/" + tenantId + "/managers", null,
                "{\"name\":\"%s\",\"email\":\"%s\"}".formatted(name, email));
    }

    private static String tenantId(String slug) throws SQLException {
        try (Connection auth = authDatabase();
             PreparedStatement sql = auth.prepareStatement("select id from tenant where slug = ?")) {
            sql.setString(1, slug);
            try (ResultSet row = sql.executeQuery()) {
                row.next();
                return row.getString(1);
            }
        }
    }

    /** {@code id|nome|perfil|ativo} no banco da Empresa, ou nulo. */
    private String tenantUser(String email) throws SQLException {
        try (Connection tenant = tenantDatabase(SLUG); PreparedStatement sql = tenant.prepareStatement(
                "select id, name, role, active from tenant_user where email = ?")) {
            sql.setString(1, email);
            try (ResultSet row = sql.executeQuery()) {
                return row.next() ? row.getString(1) + "|" + row.getString(2) + "|" + row.getString(3) + "|"
                        + row.getBoolean(4) : null;
            }
        }
    }

    private int countTenantUsers(String email) throws SQLException {
        try (Connection tenant = tenantDatabase(SLUG); PreparedStatement sql = tenant.prepareStatement(
                "select count(*) from tenant_user where email = ?")) {
            sql.setString(1, email);
            try (ResultSet row = sql.executeQuery()) {
                row.next();
                return row.getInt(1);
            }
        }
    }

    /** {@code id|hash da senha|quantos Vínculos} no autenticador, ou nulo. */
    private static String authUser(String email) throws SQLException {
        try (Connection auth = authDatabase(); PreparedStatement sql = auth.prepareStatement(
                "select u.id, u.password_hash, (select count(*) from membership m where m.user_id = u.id) "
                        + "from app_user u where u.email = ?")) {
            sql.setString(1, email);
            try (ResultSet row = sql.executeQuery()) {
                return row.next() ? row.getString(1) + "|" + row.getString(2) + "|" + row.getInt(3) : null;
            }
        }
    }

    private static byte[] inviteFor(String userId) throws SQLException {
        try (Connection auth = authDatabase(); PreparedStatement sql = auth.prepareStatement(
                "select token_hash from password_token where user_id = ?::uuid and purpose = 'INVITE' "
                        + "and used_at is null and expires_at > now() + interval '23 hours'")) {
            sql.setString(1, userId);
            try (ResultSet row = sql.executeQuery()) {
                return row.next() ? row.getBytes(1) : null;
            }
        }
    }

    /** O dono das tabelas do autenticador (auth_admin): só ele cria gatilhos. */
    private static Connection authOwner() throws SQLException {
        return DriverManager.getConnection(AUTH.getJdbcUrl(), AUTH.getUsername(), AUTH.getPassword());
    }

    private static byte[] sha256(String token) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
    }
}
