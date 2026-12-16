package com.myparking.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpMethod;

import java.sql.Connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Cadastro e consulta de Unidades na API de verdade (plano 002, T2.1; RF-01, RF-02, RN-15 a RN-17).
 * A migration {@code V2__unit.sql} chega às Empresas pelo provisionamento real.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class UnitIT extends AbstractIntegrationTest {

    private static final String UNIT_A = "unit-a";
    private static final String UNIT_B = "unit-b";

    @BeforeAll
    void createTenantsAndOneUnit() {
        createTenant("Unidades A", UNIT_A, "22333444000181");
        createTenant("Unidades B", UNIT_B, "33444555000181");
        assertThat(call(HttpMethod.POST, "/units", UNIT_A, unit("  Centro ", "sc")).status()).isEqualTo(201);
        assertThat(call(HttpMethod.POST, "/units", UNIT_A, unit("Aeroporto", "SC")).status()).isEqualTo(201);
    }

    @Test
    void createsWithLocationNormalizingNameAndState() {
        Reply created = call(HttpMethod.POST, "/units", UNIT_A, unit("Norte", "PR"));

        assertThat(created.status()).isEqualTo(201);
        assertThat(created.body()).contains("\"name\":\"Norte\"", "\"state\":\"PR\"", "\"createdAt\":\"20");
        Reply centro = call(HttpMethod.GET, "/units", UNIT_A, null);
        assertThat(centro.body()).contains("\"name\":\"Centro\"", "\"state\":\"SC\""); // "  Centro " e "sc"
    }

    @Test
    void theSameNameInAnyCaseIsRefusedInTheSameTenant() {
        Reply duplicate = call(HttpMethod.POST, "/units", UNIT_A, unit("CENTRO", "SC"));

        assertThat(duplicate.status()).isEqualTo(409);
        assertThat(duplicate.body()).contains("\"code\":\"UNIT_ALREADY_EXISTS\"");
    }

    @Test
    void theSameNameIsAcceptedInAnotherTenant() {
        assertThat(call(HttpMethod.POST, "/units", UNIT_B, unit("Centro", "SC")).status()).isEqualTo(201);
    }

    @Test
    void listsByNameAndGetsById() {
        Reply list = call(HttpMethod.GET, "/units", UNIT_A, null);
        String firstId = list.body().replaceAll("^\\[\\{\"id\":(\\d+),.*", "$1");

        assertThat(list.status()).isEqualTo(200);
        assertThat(list.body().indexOf("\"Aeroporto\"")).as("ordenado por nome")
                .isNotNegative().isLessThan(list.body().indexOf("\"Centro\""));
        assertThat(call(HttpMethod.GET, "/units/" + firstId, UNIT_A, null).body()).contains("\"name\":\"Aeroporto\"");
    }

    @Test
    void aUnitThatDoesNotExistIs404() {
        Reply missing = call(HttpMethod.GET, "/units/999999", UNIT_A, null);

        assertThat(missing.status()).isEqualTo(404);
        assertThat(missing.body()).contains("\"code\":\"UNIT_NOT_FOUND\"");
    }

    @Test
    void anInvalidStateIs400() {
        Reply invalid = call(HttpMethod.POST, "/units", UNIT_A, unit("Sul", "XX"));

        assertThat(invalid.status()).isEqualTo(400);
        assertThat(invalid.body()).contains("UF deve ser uma das 27 siglas");
    }

    @Test
    void thereIsNoWayToDeleteAUnit() {
        assertThat(call(HttpMethod.DELETE, "/units/1", UNIT_A, null).status()).isEqualTo(405);
    }

    /**
     * A segunda camada, sem a API no caminho: um INSERT direto no banco da Empresa, com o login
     * dela, de um nome que só difere nas maiúsculas. Quem recusa é o índice ux_unit_name.
     */
    @Test
    void theDatabaseItselfRefusesTheSameNameInAnyCase() throws Exception {
        try (Connection db = tenantDatabase(UNIT_A)) {
            assertThatThrownBy(() -> db.createStatement().executeUpdate("""
                    insert into unit (name, address, city, state, created_at, updated_at)
                    values ('cEnTrO', 'Rua XV, 100', 'Joinville', 'SC', now(), now())"""))
                    .hasMessageContaining("ux_unit_name");
        }
    }

    // Edição (T2.2, RF-03). Cada teste cria a própria Unidade, com nomes que não mudam a ordem
    // conferida em listsByNameAndGetsById ("Aeroporto" continua a primeira).

    @Test
    void editReplacesNameAndAddressAndAcceptsChangingOnlyTheCase() {
        long leste = idOf(call(HttpMethod.POST, "/units", UNIT_A, unit("Leste", "SC")));

        Reply edited = call(HttpMethod.PUT, "/units/" + leste, UNIT_A,
                "{\"name\":\"LESTE\",\"address\":\"Rua 9, 900\",\"city\":\"Blumenau\",\"state\":\"sc\",\"capacity\":{\"car\":500,\"motorcycle\":500}}");

        assertThat(edited.status()).isEqualTo(200);
        assertThat(edited.body()).contains("\"name\":\"LESTE\"", "\"address\":\"Rua 9, 900\"", "\"city\":\"Blumenau\"");
        assertThat(call(HttpMethod.GET, "/units/" + leste, UNIT_A, null).body()).contains("\"name\":\"LESTE\"");
    }

    @Test
    void editToTheNameOfAnotherUnitIs409AndChangesNothing() {
        long oeste = idOf(call(HttpMethod.POST, "/units", UNIT_A, unit("Oeste", "SC")));

        Reply edited = call(HttpMethod.PUT, "/units/" + oeste, UNIT_A, unit("aeroporto", "SC"));

        assertThat(edited.status()).isEqualTo(409);
        assertThat(edited.body()).contains("\"code\":\"UNIT_ALREADY_EXISTS\"");
        assertThat(call(HttpMethod.GET, "/units/" + oeste, UNIT_A, null).body()).contains("\"name\":\"Oeste\"");
    }

    @Test
    void editOfAUnitThatDoesNotExistIs404() {
        Reply missing = call(HttpMethod.PUT, "/units/999999", UNIT_A, unit("Sul", "SC"));

        assertThat(missing.status()).isEqualTo(404);
        assertThat(missing.body()).contains("\"code\":\"UNIT_NOT_FOUND\"");
    }

    // A Capacidade e a Política (plano 005, T3.2; RF-06, RN-01, RN-05).

    @Test
    void withoutTheCapacityTheCreationIs400() {
        Reply missing = call(HttpMethod.POST, "/units", UNIT_A,
                "{\"name\":\"Vagas sem\",\"address\":\"Rua XV, 100\",\"city\":\"Joinville\",\"state\":\"SC\"}");
        Reply noMotorcycle = call(HttpMethod.POST, "/units", UNIT_A,
                "{\"name\":\"Vagas sem moto\",\"address\":\"Rua XV, 100\",\"city\":\"Joinville\",\"state\":\"SC\","
                        + "\"capacity\":{\"car\":10}}");
        Reply tooMany = call(HttpMethod.POST, "/units", UNIT_A, unit("Vagas demais", 10_000, 0, null));

        assertThat(missing.status()).isEqualTo(400);
        assertThat(missing.body()).contains("Capacidade é obrigatória");
        assertThat(noMotorcycle.status()).isEqualTo(400);
        assertThat(noMotorcycle.body()).contains("Capacidade de motos é obrigatória");
        assertThat(tooMany.status()).isEqualTo(400);
        assertThat(tooMany.body()).contains("Capacidade de carros deve ser no máximo 9999");
    }

    @Test
    void theResponseCarriesTheCapacityAndThePolicy() {
        Reply created = call(HttpMethod.POST, "/units", UNIT_A, unit("Vagas Leste", 40, 0, true));
        Reply withDefault = call(HttpMethod.POST, "/units", UNIT_A, unit("Vagas Oeste", 5, 5, null));

        assertThat(created.status()).isEqualTo(201);
        assertThat(created.body()).contains("\"capacity\":{\"car\":40,\"motorcycle\":0}", "\"overCapacityAllowed\":true");
        assertThat(call(HttpMethod.GET, "/units/" + idOf(created), UNIT_A, null).body())
                .contains("\"capacity\":{\"car\":40,\"motorcycle\":0}");
        assertThat(withDefault.body()).as("sem a Política: recusar").contains("\"overCapacityAllowed\":false");
    }

    /**
     * RN-05: com 2 carros no pátio, a Capacidade de carros não desce para 1; desce para 2; e o mesmo valor
     * passa sempre. Os carros entram pela API (Check-in), e a Ocupação vem do contador.
     */
    @Test
    void theCapacityCannotGoBelowTheCarsInside() {
        long unit = idOf(call(HttpMethod.POST, "/units", UNIT_A, unit("Vagas Sul", 5, 3, false)));
        priceTable(unit);
        checkIn(unit, "CAP1A11");
        checkIn(unit, "CAP2B22");

        Reply below = call(HttpMethod.PUT, "/units/" + unit, UNIT_A, unit("Vagas Sul", 1, 3, false));
        Reply toTheOccupancy = call(HttpMethod.PUT, "/units/" + unit, UNIT_A, unit("Vagas Sul", 2, 3, false));
        Reply theSame = call(HttpMethod.PUT, "/units/" + unit, UNIT_A, unit("Vagas Sul", 2, 3, true));

        assertThat(below.status()).isEqualTo(409);
        assertThat(below.body()).contains("\"code\":\"CAPACITY_BELOW_OCCUPANCY\"", "há 2 Vagas ocupadas");
        assertThat(toTheOccupancy.status()).isEqualTo(200);
        assertThat(theSame.status()).isEqualTo(200);
        assertThat(theSame.body()).contains("\"capacity\":{\"car\":2,\"motorcycle\":3}", "\"overCapacityAllowed\":true");
    }

    private void priceTable(long unit) {
        String rates = "{\"toleranceMinutes\":15,\"firstHourPrice\":10.00,\"fractionMinutes\":15,"
                + "\"fractionPrice\":3.00,\"dailyCap\":50.00}";
        assertThat(call(HttpMethod.PUT, "/units/" + unit + "/price-table", UNIT_A,
                "{\"car\":" + rates + ",\"motorcycle\":" + rates + "}").status()).isEqualTo(200);
    }

    private void checkIn(long unit, String plate) {
        assertThat(call(HttpMethod.POST, "/units/" + unit + "/stays", UNIT_A,
                "{\"licensePlate\":\"" + plate + "\",\"brand\":\"Fiat\",\"model\":\"Argo\"}").status()).isEqualTo(201);
    }

    private static String unit(String name, int cars, int motorcycles, Boolean overCapacityAllowed) {
        return ("{\"name\":\"%s\",\"address\":\"Rua XV, 100\",\"city\":\"Joinville\",\"state\":\"SC\","
                + "\"capacity\":{\"car\":%d,\"motorcycle\":%d}%s}").formatted(name, cars, motorcycles,
                overCapacityAllowed == null ? "" : ",\"overCapacityAllowed\":" + overCapacityAllowed);
    }

    private static long idOf(Reply created) {
        assertThat(created.status()).isEqualTo(201);
        return Long.parseLong(created.body().replaceAll("^\\{\"id\":(\\d+),.*", "$1"));
    }

    private static String unit(String name, String state) {
        return "{\"name\":\"%s\",\"address\":\"Rua XV, 100\",\"city\":\"Joinville\",\"state\":\"%s\",\"capacity\":{\"car\":500,\"motorcycle\":500}}"
                .formatted(name, state);
    }
}
