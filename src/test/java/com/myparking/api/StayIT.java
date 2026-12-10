package com.myparking.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpMethod;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Check-in e consultas de Estadias na API de verdade (plano 002, T4.2; RF-06, RF-08, RF-09, RN-01 a
 * RN-09). A migration {@code V4__stay.sql} chega à Empresa pelo provisionamento real.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StayIT extends AbstractIntegrationTest {

    private static final String STAY_A = "stay-a";
    private static final String RATES =
            "{\"toleranceMinutes\":15,\"firstHourPrice\":10.00,\"fractionMinutes\":15,\"fractionPrice\":3.00,\"dailyCap\":50.00}";

    private long centro;
    private long norte;
    private long semTabela;
    private long centroTable;

    @BeforeAll
    void createTenantUnitsAndTables() {
        createTenant("Estadias A", STAY_A, "55666777000181");
        centro = idOf(call(HttpMethod.POST, "/units", STAY_A, unit("Centro")));
        norte = idOf(call(HttpMethod.POST, "/units", STAY_A, unit("Norte")));
        semTabela = idOf(call(HttpMethod.POST, "/units", STAY_A, unit("Sem tabela")));
        centroTable = idOf(call(HttpMethod.PUT, "/units/" + centro + "/price-table", STAY_A, table()), 200);
        idOf(call(HttpMethod.PUT, "/units/" + norte + "/price-table", STAY_A, table()), 200);
    }

    @Test
    void checkInOpensAStayWithTheCatalogNamesTheTypeAndTheCurrentTable() {
        Reply created = checkIn(centro, "abc-1234", "fiat", "argo");

        assertThat(created.status()).isEqualTo(201);
        assertThat(created.body()).contains("\"unitId\":" + centro, "\"priceTableVersionId\":" + centroTable,
                "\"licensePlate\":\"ABC1234\"", "\"brand\":\"Fiat\"", "\"model\":\"Argo\"",
                "\"vehicleType\":\"CAR\"", "\"checkInAt\":\"20", "\"checkOutAt\":null", "\"amount\":null");
        long id = idOf(created);
        assertThat(call(HttpMethod.GET, "/stays/" + id, STAY_A, null).body()).isEqualTo(created.body());
    }

    @Test
    void theTypeComesFromTheModel() {
        Reply moto = checkIn(centro, "MOT1A23", "Honda", "CG 160");

        assertThat(moto.status()).isEqualTo(201);
        assertThat(moto.body()).contains("\"vehicleType\":\"MOTORCYCLE\"");
    }

    @Test
    void theSamePlateCannotHaveTwoOpenStaysInTheUnitButCanInAnother() {
        assertThat(checkIn(centro, "DUP1234", "Fiat", "Argo").status()).isEqualTo(201);

        Reply again = checkIn(centro, "dup-1234", "Fiat", "Argo");
        Reply otherUnit = checkIn(norte, "DUP1234", "Fiat", "Argo");

        assertThat(again.status()).isEqualTo(409);
        assertThat(again.body()).contains("\"code\":\"STAY_ALREADY_OPEN\"").doesNotContain("DUP1234");
        assertThat(otherUnit.status()).isEqualTo(201);
    }

    @Test
    void aUnitWithoutPriceTableRefusesTheCheckIn() {
        Reply refused = checkIn(semTabela, "SEM1234", "Fiat", "Argo");

        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.body()).contains("\"code\":\"PRICE_TABLE_REQUIRED\"");
    }

    @Test
    void whatIsNotInTheCatalogOrIsNotAPlateIs400() {
        Reply fusca = checkIn(centro, "FUS1234", "Fiat", "Fusca");
        Reply plate = checkIn(centro, "ABC12345", "Fiat", "Argo");

        assertThat(fusca.status()).isEqualTo(400);
        assertThat(fusca.body()).contains("\"code\":\"VEHICLE_NOT_IN_CATALOG\"");
        assertThat(plate.status()).isEqualTo(400);
        assertThat(plate.body()).contains("\"field\":\"licensePlate\"");
    }

    /** RN-09: mudar a Tabela depois do Check-in não muda a versão da Estadia. */
    @Test
    void aNewPriceTableDoesNotChangeTheVersionOfAnOpenStay() {
        long stay = idOf(checkIn(norte, "TAB1234", "Fiat", "Argo"));
        String before = call(HttpMethod.GET, "/stays/" + stay, STAY_A, null).body();

        long newVersion = idOf(call(HttpMethod.PUT, "/units/" + norte + "/price-table", STAY_A, table()), 200);

        String after = call(HttpMethod.GET, "/stays/" + stay, STAY_A, null).body();
        assertThat(after).isEqualTo(before).doesNotContain("\"priceTableVersionId\":" + newVersion + ",");
    }

    @Test
    void theOpenStaysOfAUnitComeOldestFirst() {
        long lista = idOf(call(HttpMethod.POST, "/units", STAY_A, unit("Lista")));
        idOf(call(HttpMethod.PUT, "/units/" + lista + "/price-table", STAY_A, table()), 200);
        long first = idOf(checkIn(lista, "PRI1234", "Fiat", "Argo"));
        long second = idOf(checkIn(lista, "SEG1234", "Fiat", "Argo"));

        Reply list = call(HttpMethod.GET, "/units/" + lista + "/stays", STAY_A, null);

        assertThat(list.status()).isEqualTo(200);
        assertThat(list.body()).startsWith("[{\"id\":" + first + ",").contains("{\"id\":" + second + ",");
        assertThat(call(HttpMethod.GET, "/units/999999/stays", STAY_A, null).status()).isEqualTo(404);
        assertThat(call(HttpMethod.GET, "/stays/999999", STAY_A, null).body()).contains("\"code\":\"STAY_NOT_FOUND\"");
    }

    private Reply checkIn(long unitId, String plate, String brand, String model) {
        return call(HttpMethod.POST, "/units/" + unitId + "/stays", STAY_A,
                "{\"licensePlate\":\"%s\",\"brand\":\"%s\",\"model\":\"%s\"}".formatted(plate, brand, model));
    }

    private static String table() {
        return "{\"car\":" + RATES + ",\"motorcycle\":" + RATES + "}";
    }

    private static String unit(String name) {
        return "{\"name\":\"%s\",\"address\":\"Rua XV, 100\",\"city\":\"Joinville\",\"state\":\"SC\"}".formatted(name);
    }

    private static long idOf(Reply reply) {
        return idOf(reply, 201);
    }

    private static long idOf(Reply reply, int status) {
        assertThat(reply.status()).as(reply.body()).isEqualTo(status);
        Matcher id = Pattern.compile("^\\{\"id\":(\\d+),").matcher(reply.body());
        assertThat(id.find()).isTrue();
        return Long.parseLong(id.group(1));
    }
}
