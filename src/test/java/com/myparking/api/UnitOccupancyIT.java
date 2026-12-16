package com.myparking.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpMethod;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * O endpoint de Vagas (plano 005, T3.4; RF-08, RN-06, RN-07): por Unidade, a Capacidade, a Ocupação e as
 * Vagas livres de cada tipo. O alcance do Operador fica no {@code OperatorUnitsIT}, que já tem o Operador.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class UnitOccupancyIT extends AbstractIntegrationTest {

    private static final String TENANT = "vagas";
    private static final String RATES =
            "{\"toleranceMinutes\":15,\"firstHourPrice\":10.00,\"fractionMinutes\":15,\"fractionPrice\":3.00,\"dailyCap\":50.00}";

    private long centro;

    @BeforeAll
    void createUnitsAndCars() {
        createTenant("Vagas", TENANT, "50050050000585");
        // Centro: 2 Vagas de carro com a Política "permitir", e 3 carros dentro (um acima da Capacidade).
        centro = unit("Centro", 2, 4, true);
        unit("Norte", 10, 0, false);
        for (String plate : new String[]{"VAG1A11", "VAG2B22", "VAG3C33"}) {
            checkIn(centro, plate, "Fiat", "Argo");
        }
        checkIn(centro, "VAG4D44", "Honda", "CG 160");
    }

    @Test
    void showsCapacityOccupancyAndAvailableByTypeWithoutNegativeNumbers() {
        Reply occupancy = call(HttpMethod.GET, "/units/occupancy", TENANT, null);

        assertThat(occupancy.status()).isEqualTo(200);
        assertThat(occupancy.body()).isEqualTo(("["
                + "{\"id\":%d,\"name\":\"Centro\",\"address\":\"Rua XV, 100\",\"overCapacityAllowed\":true,"
                + "\"car\":{\"capacity\":2,\"occupancy\":3,\"available\":0},"
                + "\"motorcycle\":{\"capacity\":4,\"occupancy\":1,\"available\":3}},"
                + "{\"id\":%d,\"name\":\"Norte\",\"address\":\"Rua XV, 100\",\"overCapacityAllowed\":false,"
                + "\"car\":{\"capacity\":10,\"occupancy\":0,\"available\":10},"
                + "\"motorcycle\":{\"capacity\":0,\"occupancy\":0,\"available\":0}}"
                + "]").formatted(centro, centro + 1));
    }

    /** O caminho fixo não é confundido com o {@code /units/{id}}: "occupancy" não é um id. */
    @Test
    void theFixedPathWinsOverTheUnitId() {
        assertThat(call(HttpMethod.GET, "/units/occupancy", TENANT, null).body()).doesNotContain("UNIT_NOT_FOUND");
    }

    private long unit(String name, int cars, int motorcycles, boolean overCapacityAllowed) {
        long id = idOf(call(HttpMethod.POST, "/units", TENANT, ("{\"name\":\"%s\",\"address\":\"Rua XV, 100\","
                + "\"city\":\"Joinville\",\"state\":\"SC\",\"capacity\":{\"car\":%d,\"motorcycle\":%d},"
                + "\"overCapacityAllowed\":%s}").formatted(name, cars, motorcycles, overCapacityAllowed)), 201);
        idOf(call(HttpMethod.PUT, "/units/" + id + "/price-table", TENANT,
                "{\"car\":" + RATES + ",\"motorcycle\":" + RATES + "}"), 200);
        return id;
    }

    private void checkIn(long unit, String plate, String brand, String model) {
        Reply reply = call(HttpMethod.POST, "/units/" + unit + "/stays", TENANT,
                "{\"licensePlate\":\"%s\",\"brand\":\"%s\",\"model\":\"%s\"}".formatted(plate, brand, model));
        assertThat(reply.status()).as(reply.body()).isEqualTo(201);
    }

    private static long idOf(Reply reply, int status) {
        assertThat(reply.status()).as(reply.body()).isEqualTo(status);
        Matcher id = Pattern.compile("^\\{\"id\":(\\d+),").matcher(reply.body());
        assertThat(id.find()).isTrue();
        return Long.parseLong(id.group(1));
    }
}
