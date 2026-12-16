package com.myparking.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpMethod;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * O Admin dentro das Empresas (T6.2; RN-16, ADR 0014): age como Gestor, e em troca a Empresa vê o que ele
 * fez (o nome dele nas Estadias), quando ele entrou (o último acesso na lista) e que é ele (marcado), sem
 * poder tirá-lo.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PlatformAdminInTenantIT extends AbstractIntegrationTest {

    private static final String A = "suporte-a";
    private static final String B = "suporte-b";
    private static final String TABLE = "{\"car\":%s,\"motorcycle\":%s}".formatted(
            "{\"toleranceMinutes\":15,\"firstHourPrice\":10.00,\"fractionMinutes\":15,\"fractionPrice\":3.00,\"dailyCap\":50.00}",
            "{\"toleranceMinutes\":15,\"firstHourPrice\":5.00,\"fractionMinutes\":15,\"fractionPrice\":1.50,\"dailyCap\":25.00}");
    private static final Pattern ADMIN_ROW = Pattern.compile(
            "\\{\"id\":\"([^\"]+)\",\"name\":\"Admin da plataforma\"[^}]*\"platformAdmin\":true[^}]*\"lastLoginAt\":\"([^\"]+)\"}");

    @BeforeAll
    void createTheTenants() {
        createTenant("Suporte A", A, "79179179000146");
        createTenant("Suporte B", B, "80280280000178");
    }

    @Test
    void theAdminWorksAsAManagerAndTheTenantSeesWhatHeDidAndWhenHeCameIn() throws SQLException {
        Login admin = login(ADMIN_EMAIL, ADMIN_PASSWORD, A);

        String unit = numericId(call(HttpMethod.POST, "/units", null,
                "{\"name\":\"Centro\",\"address\":\"Rua XV, 100\",\"city\":\"Joinville\",\"state\":\"SC\",\"capacity\":{\"car\":500,\"motorcycle\":500}}", admin.headers()));
        assertThat(call(HttpMethod.PUT, "/units/" + unit + "/price-table", null, TABLE, admin.headers()).status())
                .isEqualTo(200);
        Reply checkIn = call(HttpMethod.POST, "/units/" + unit + "/stays", null,
                "{\"licensePlate\":\"ADM1N23\",\"brand\":\"Fiat\",\"model\":\"Argo\"}", admin.headers());
        assertThat(checkIn.status()).isEqualTo(201);
        assertThat(checkIn.body()).as("o que ele fez").contains("\"checkInBy\":\"Admin da plataforma\"");

        AdminRow first = adminRowIn(call(HttpMethod.GET, "/users", A, null)); // a lista do Gestor
        assertThat(first.lastLoginAt()).as("quando ele entrou").isNotNull();

        // O relógio da API anda de segundo em segundo (ClockConfig) e as duas entradas cabem no mesmo: o último acesso volta um dia no banco, para a próxima
        // entrada provar que o atualiza.
        try (Connection tenant = tenantDatabase(A); Statement sql = tenant.createStatement()) {
            sql.executeUpdate("update tenant_user set last_login_at = last_login_at - interval '1 day' "
                    + "where id = '" + first.id() + "'");
        }
        login(ADMIN_EMAIL, ADMIN_PASSWORD, A);
        AdminRow second = adminRowIn(call(HttpMethod.GET, "/users", A, null));
        assertThat(second.id()).as("o mesmo cadastro, não um novo").isEqualTo(first.id());
        assertThat(second.lastLoginAt()).as("cada entrada atualiza (o valor de um dia atrás foi trocado)")
                .isAfter(first.lastLoginAt().minus(Duration.ofHours(1)));
    }

    @Test
    void theManagerCannotRemoveTheAdminNorChangeHisRole() {
        login(ADMIN_EMAIL, ADMIN_PASSWORD, A);
        String adminId = adminRowIn(call(HttpMethod.GET, "/users", A, null)).id();

        Reply revoke = call(HttpMethod.DELETE, "/users/" + adminId + "/membership", A, null);
        Reply changeRole = call(HttpMethod.PUT, "/users/" + adminId + "/role", A, "{\"role\":\"OPERATOR\"}");

        assertThat(revoke.status()).isEqualTo(403);
        assertThat(changeRole.status()).isEqualTo(403);
        assertThat(call(HttpMethod.GET, "/users", A, null).body()).as("continua ativo")
                .containsPattern("\"name\":\"Admin da plataforma\"[^}]*\"active\":true");
    }

    @Test
    void theAdminOnlyAppearsInTheTenantsHeEntered() {
        login(ADMIN_EMAIL, ADMIN_PASSWORD, A);

        assertThat(call(HttpMethod.GET, "/users", B, null).body()).doesNotContain("Admin da plataforma");
    }

    @Test
    void theManagerSeesHisTeamLastAccessAndNullForWhoNeverCameIn() {
        Reply team = call(HttpMethod.GET, "/users", A, null); // o Gestor já entrou para fazer esta chamada

        assertThat(team.body()).containsPattern(
                "\"email\":\"" + Pattern.quote(managerEmail(A)) + "\"[^}]*\"lastLoginAt\":\"[^\"]+\"");
        String pending = "pendente-" + System.nanoTime() + "@suporte.test";
        call(HttpMethod.POST, "/users", A, "{\"name\":\"Pendente\",\"email\":\"%s\",\"role\":\"OPERATOR\"}".formatted(pending));
        assertThat(call(HttpMethod.GET, "/users", A, null).body())
                .containsPattern("\"email\":\"" + Pattern.quote(pending) + "\"[^}]*\"lastLoginAt\":null");
    }

    private record AdminRow(String id, Instant lastLoginAt) {
    }

    private static AdminRow adminRowIn(Reply team) {
        Matcher row = ADMIN_ROW.matcher(team.body());
        assertThat(row.find()).as("o Admin marcado na lista: %s", team.body()).isTrue();
        return new AdminRow(row.group(1), Instant.parse(row.group(2)));
    }

    private static String numericId(Reply created) {
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        return created.body().replaceAll("^\\{\"id\":(\\d+),.*", "$1");
    }
}
