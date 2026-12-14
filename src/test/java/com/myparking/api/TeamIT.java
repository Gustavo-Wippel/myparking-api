package com.myparking.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpMethod;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A equipe da Empresa (T5.1; RF-08, RF-09; RN-02, RN-09, RN-11, RN-12, RN-16): o Gestor cadastra Operadores,
 * concede Vínculo a Consultores, lista e reenvia Convites.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TeamIT extends AbstractIntegrationTest {

    private static final String A = "equipe-a";
    private static final String B = "equipe-b";
    private static final String PASSWORD = "Senha Da Equipe 2026!";
    private static final Pattern LINK = Pattern.compile("#token=([A-Za-z0-9_-]{43})");

    @BeforeAll
    void createTheTenants() {
        createTenant("Equipe A", A, "89089089000118");
        createTenant("Equipe B", B, "90190190000140");
    }

    @Test
    void theManagerRegistersAnOperatorWhoReceivesTheInvite() throws SQLException {
        String email = newEmail("operador");

        Reply reply = register(A, "Olga Operadora", email, "OPERATOR");

        assertThat(reply.status()).isEqualTo(201);
        assertThat(reply.body()).contains("\"role\":\"OPERATOR\"", "\"invited\":true");
        assertThat(lastMailTo(email)).contains("Olga Operadora", "Equipe A", "como Operador");
        assertThat(membershipIsConsultant(email, A)).isFalse();
    }

    @Test
    void anExistingConsultantGetsTheMembershipWithoutAnInviteAndKeepsHisPassword() throws SQLException {
        String email = newEmail("consultor");
        assertThat(register(A, "Carla Consultora", email, "CONSULTANT").status()).isEqualTo(201);
        acceptInvite(email);
        int mailsBefore = mailCountTo(email);

        Reply reply = register(B, "Carla na B", email, "CONSULTANT");

        assertThat(reply.status()).isEqualTo(201);
        assertThat(reply.body()).contains("\"invited\":false", "\"role\":\"CONSULTANT\"");
        assertThat(mailCountTo(email)).as("nenhum Convite novo").isEqualTo(mailsBefore);
        assertThat(membershipIsConsultant(email, B)).isTrue();
        Reply login = call(HttpMethod.POST, "/auth/login", null,
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, PASSWORD));
        assertThat(login.body()).as("a senha dele vale nas duas").contains("\"slug\":\"" + A + "\"",
                "\"slug\":\"" + B + "\"");
    }

    @Test
    void anOperatorOfAnotherTenantIsA500AsOperatorOrAsConsultant() {
        String email = newEmail("operador-de-a");
        assertThat(register(A, "Otto", email, "OPERATOR").status()).isEqualTo(201);

        Reply asOperator = register(B, "Otto na B", email, "OPERATOR");
        Reply asConsultant = register(B, "Otto na B", email, "CONSULTANT");

        for (Reply reply : new Reply[]{asOperator, asConsultant}) {
            assertThat(reply.status()).isEqualTo(500);
            assertThat(reply.body()).contains("INTERNAL_ERROR").doesNotContain(email);
        }
    }

    @Test
    void theConsultantCannotGetASecondMembershipInTheSameTenant() {
        String email = newEmail("consultor-repetido");
        assertThat(register(A, "Caio", email, "CONSULTANT").status()).isEqualTo(201);

        assertThat(register(A, "Caio de novo", email, "CONSULTANT").status()).isEqualTo(500);
    }

    @Test
    void theResentInviteInvalidatesThePreviousLink() {
        String email = newEmail("reenvio");
        String id = idOf(register(A, "Rita", email, "OPERATOR"));
        String first = tokenIn(lastMailTo(email));

        assertThat(call(HttpMethod.POST, "/users/" + id + "/invitation", A, null).status()).isEqualTo(204);
        String second = tokenIn(lastMailTo(email));

        assertThat(second).isNotEqualTo(first);
        assertThat(confirm(first).status()).isEqualTo(400);
        assertThat(confirm(second).status()).isEqualTo(204);
        Reply again = call(HttpMethod.POST, "/users/" + id + "/invitation", A, null);
        assertThat(again.status()).as("a senha já foi definida").isEqualTo(409);
        assertThat(again.body()).contains("INVITATION_ALREADY_ACCEPTED");
    }

    @Test
    void aUserOfAnotherTenantIsNotFoundHere() {
        String id = idOf(register(B, "Bia", newEmail("de-b"), "OPERATOR"));

        Reply reply = call(HttpMethod.POST, "/users/" + id + "/invitation", A, null);

        assertThat(reply.status()).isEqualTo(404);
        assertThat(reply.body()).contains("USER_NOT_FOUND");
    }

    @Test
    void theListShowsPendingInvitesAndTheAdminMarked() {
        String email = newEmail("na-lista");
        register(A, "Lia da Lista", email, "OPERATOR");
        login(ADMIN_EMAIL, ADMIN_PASSWORD, A); // o Admin entra na Empresa e ganha o cadastro (RN-16)

        Reply reply = call(HttpMethod.GET, "/users", A, null);

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body())
                .contains("\"name\":\"Lia da Lista\",\"email\":\"" + email + "\",\"role\":\"OPERATOR\",\"active\":true,"
                        + "\"platformAdmin\":false,\"invitationPending\":true")
                .contains("\"name\":\"Admin da plataforma\"")
                .contains("\"platformAdmin\":true,\"invitationPending\":false")
                .contains("\"email\":\"" + managerEmail(A) + "\"")
                .doesNotContain("\"email\":\"" + managerEmail(B) + "\"");
    }

    @Test
    void onlyTheManagerReachesTheTeam() {
        String email = newEmail("operador-curioso");
        register(A, "Oscar", email, "OPERATOR");
        acceptInvite(email);
        Login operator = login(email, PASSWORD);

        Reply list = call(HttpMethod.GET, "/users", null, null, operator.headers());
        Reply create = call(HttpMethod.POST, "/users", null,
                "{\"name\":\"X\",\"email\":\"%s\",\"role\":\"OPERATOR\"}".formatted(newEmail("x")), operator.headers());

        assertThat(list.status()).isEqualTo(403);
        assertThat(list.body()).contains("\"code\":\"ACCESS_DENIED\"");
        assertThat(create.status()).isEqualTo(403);
    }

    @Test
    void theManagerDoesNotRegisterOrReinviteAnotherManager() {
        Reply asManager = register(A, "Outro Gestor", newEmail("gestor"), "MANAGER");
        assertThat(asManager.status()).isEqualTo(400);
        assertThat(asManager.body()).contains("VALIDATION_ERROR", "\"field\":\"role\"");

        String email = newEmail("segundo-gestor");
        Reply byAdmin = call(HttpMethod.POST, "/platform/tenants/" + tenantIdOf(A) + "/managers", null,
                "{\"name\":\"Segundo Gestor\",\"email\":\"%s\"}".formatted(email));
        String id = idOf(byAdmin);

        assertThat(call(HttpMethod.POST, "/users/" + id + "/invitation", A, null).status())
                .as("o Gestor não mexe em outro Gestor (RN-09)").isEqualTo(403);
        Login adminInA = login(ADMIN_EMAIL, ADMIN_PASSWORD, A);
        assertThat(call(HttpMethod.POST, "/users/" + id + "/invitation", null, null, adminInA.headers()).status())
                .as("o Admin pode (RN-16)").isEqualTo(204);
    }

    @Test
    void registeringTakesAtLeastTheMinimumTime() {
        long start = System.nanoTime();
        register(A, "Tempo", newEmail("tempo"), "OPERATOR");
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(elapsedMs).isGreaterThanOrEqualTo(200);
    }

    private Reply register(String tenant, String name, String email, String role) {
        return call(HttpMethod.POST, "/users", tenant,
                "{\"name\":\"%s\",\"email\":\"%s\",\"role\":\"%s\"}".formatted(name, email, role));
    }

    private void acceptInvite(String email) {
        assertThat(confirm(tokenIn(lastMailTo(email))).status()).isEqualTo(204);
    }

    private Reply confirm(String token) {
        return call(HttpMethod.POST, "/auth/password-reset/confirm", null,
                "{\"token\":\"%s\",\"password\":\"%s\"}".formatted(token, PASSWORD));
    }

    private static String tokenIn(String mail) {
        Matcher link = LINK.matcher(mail);
        assertThat(link.find()).as("o link no e-mail").isTrue();
        return link.group(1);
    }

    private static String idOf(Reply reply) {
        assertThat(reply.status()).isEqualTo(201);
        return reply.body().replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
    }

    private static String newEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@equipe.test";
    }

    private static boolean membershipIsConsultant(String email, String slug) throws SQLException {
        try (Connection auth = authDatabase(); PreparedStatement sql = auth.prepareStatement(
                "select m.consultant from membership m join app_user u on u.id = m.user_id "
                        + "join tenant t on t.id = m.tenant_id where u.email = ? and t.slug = ?")) {
            sql.setString(1, email);
            sql.setString(2, slug);
            try (ResultSet row = sql.executeQuery()) {
                assertThat(row.next()).as("o Vínculo existe").isTrue();
                return row.getBoolean(1);
            }
        }
    }
}
