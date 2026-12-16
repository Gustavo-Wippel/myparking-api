package com.myparking.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpMethod;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Quem fez o Check-in e o Checkout (T6.1; RF-12, RN-17): a Estadia mostra os nomes, e eles continuam
 * depois da revogação, porque o cadastro na Empresa nunca é apagado (RN-19).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StayAuthorshipIT extends AbstractIntegrationTest {

    private static final String TENANT = "autoria";
    private static final String PASSWORD = "Senha De Quem Fez 2026!";
    private static final Pattern LINK = Pattern.compile("#token=([A-Za-z0-9_-]{43})");
    private static final String TABLE = "{\"car\":%s,\"motorcycle\":%s}".formatted(
            "{\"toleranceMinutes\":15,\"firstHourPrice\":10.00,\"fractionMinutes\":15,\"fractionPrice\":3.00,\"dailyCap\":50.00}",
            "{\"toleranceMinutes\":15,\"firstHourPrice\":5.00,\"fractionMinutes\":15,\"fractionPrice\":1.50,\"dailyCap\":25.00}");

    private String unit;

    @BeforeAll
    void createTheTenantAndTheUnit() {
        createTenant("Autoria", TENANT, "68068068000146");
        Reply created = call(HttpMethod.POST, "/units", TENANT,
                "{\"name\":\"Centro\",\"address\":\"Rua XV, 100\",\"city\":\"Joinville\",\"state\":\"SC\",\"capacity\":{\"car\":500,\"motorcycle\":500}}");
        unit = numericId(created);
        assertThat(call(HttpMethod.PUT, "/units/" + unit + "/price-table", TENANT, TABLE).status()).isEqualTo(200);
    }

    @Test
    void theStayShowsWhoDidTheCheckInAndTheCheckOutEvenAfterTheRevocation() {
        String email = "otto-" + UUID.randomUUID() + "@autoria.test";
        String operatorId = idOf(call(HttpMethod.POST, "/users", TENANT,
                "{\"name\":\"Otto Operador\",\"email\":\"%s\",\"role\":\"OPERATOR\"}".formatted(email)));
        acceptInvite(email);
        assertThat(call(HttpMethod.PUT, "/users/" + operatorId + "/units", TENANT, "{\"unitIds\":[" + unit + "]}")
                .status()).isEqualTo(200);
        Login operator = login(email, PASSWORD);

        Reply checkIn = call(HttpMethod.POST, "/units/" + unit + "/stays", TENANT, vehicle("QFZ1A23"));
        String stay = numericId(checkIn);
        assertThat(checkIn.body()).contains("\"checkInBy\":\"Gestor de Teste\"", "\"checkOutBy\":null");
        assertThat(call(HttpMethod.GET, "/units/" + unit + "/stays", TENANT, null).body())
                .as("a lista também").contains("\"checkInBy\":\"Gestor de Teste\"");

        Reply checkOut = call(HttpMethod.POST, "/stays/" + stay + "/checkout", null, null, operator.headers());
        assertThat(checkOut.status()).isEqualTo(200);
        assertThat(checkOut.body()).contains("\"checkInBy\":\"Gestor de Teste\"", "\"checkOutBy\":\"Otto Operador\"");

        assertThat(call(HttpMethod.DELETE, "/users/" + operatorId + "/membership", TENANT, null).status()).isEqualTo(204);

        assertThat(call(HttpMethod.GET, "/stays/" + stay, TENANT, null).body())
                .as("o nome continua depois da revogação (RN-19)")
                .contains("\"checkInBy\":\"Gestor de Teste\"", "\"checkOutBy\":\"Otto Operador\"");
    }

    @Test
    void aStayFromBeforeTheChangeHasNoAuthorAndTheDatabaseRefusesACheckOutAuthorWithoutCheckOut()
            throws SQLException {
        String stay = numericId(call(HttpMethod.POST, "/units/" + unit + "/stays", TENANT, vehicle("QFZ2B34")));
        try (Connection tenant = tenantDatabase(TENANT); Statement sql = tenant.createStatement()) {
            // Como as Estadias de antes da V8: ninguém registrado.
            sql.executeUpdate("update stay set check_in_by = null where id = " + stay);

            assertThat(call(HttpMethod.GET, "/stays/" + stay, TENANT, null).body()).contains("\"checkInBy\":null");

            Throwable refused = catchThrowable(() -> sql.executeUpdate(
                    "update stay set check_out_by = (select id from tenant_user limit 1) where id = " + stay));
            assertThat(refused).as("quem fez o Checkout sem Checkout").hasMessageContaining("ck_stay_check_out_by");
        }
    }

    private void acceptInvite(String email) {
        Matcher link = LINK.matcher(lastMailTo(email));
        assertThat(link.find()).isTrue();
        assertThat(call(HttpMethod.POST, "/auth/password-reset/confirm", null,
                "{\"token\":\"%s\",\"password\":\"%s\"}".formatted(link.group(1), PASSWORD)).status()).isEqualTo(204);
    }

    private static String vehicle(String plate) {
        return "{\"licensePlate\":\"%s\",\"brand\":\"Fiat\",\"model\":\"Argo\"}".formatted(plate);
    }

    private static String numericId(Reply created) {
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        return created.body().replaceAll("^\\{\"id\":(\\d+),.*", "$1");
    }

    private static String idOf(Reply created) {
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        return created.body().replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
    }
}
