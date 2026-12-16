package com.myparking.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpMethod;

import java.sql.Connection;
import java.sql.ResultSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A Tabela de preços versionada na API de verdade (plano 002, T3.2; RF-04, RF-05, RN-10, RN-11, D32,
 * ADR 0008). A migration {@code V3__price_table.sql} chega à Empresa pelo provisionamento real.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PriceTableIT extends AbstractIntegrationTest {

    private static final String PRICE_A = "price-a";

    private static final String CAR = rates("15", "10.00", "15", "3.00", "50.00");
    private static final String MOTORCYCLE = rates("15", "5.00", "15", "1.50", "25.00");

    private long centro;
    private long norte;

    @BeforeAll
    void createTenantAndUnits() {
        createTenant("Preços A", PRICE_A, "44555666000181");
        centro = idOf(call(HttpMethod.POST, "/units", PRICE_A, unit("Centro")));
        norte = idOf(call(HttpMethod.POST, "/units", PRICE_A, unit("Norte")));
    }

    @Test
    void eachPutAddsAVersionAndTheLastOneIsTheCurrent() throws Exception {
        Reply first = call(HttpMethod.PUT, path(centro), PRICE_A, table(CAR, MOTORCYCLE));
        Reply second = call(HttpMethod.PUT, path(centro), PRICE_A,
                table(rates("10", "12.00", "20", "4.00", "60.00"), MOTORCYCLE));

        assertThat(first.status()).isEqualTo(200);
        assertThat(second.status()).isEqualTo(200);
        Reply current = call(HttpMethod.GET, path(centro), PRICE_A, null);
        assertThat(current.status()).isEqualTo(200);
        assertThat(current.body()).isEqualTo(second.body())
                .contains("\"unitId\":" + centro, "\"validFrom\":\"20")
                .contains("\"car\":{\"toleranceMinutes\":10,\"firstHourPrice\":12.00,\"fractionMinutes\":20,"
                        + "\"fractionPrice\":4.00,\"dailyCap\":60.00}");

        // As duas versões estão no banco, e a primeira ficou como era (só se acrescenta).
        try (Connection db = tenantDatabase(PRICE_A);
             ResultSet rows = db.createStatement().executeQuery(
                     "select car_first_hour_price from price_table_version where unit_id = " + centro
                             + " order by id")) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getBigDecimal(1)).isEqualByComparingTo("10.00");
            assertThat(rows.next()).isTrue();
            assertThat(rows.getBigDecimal(1)).isEqualByComparingTo("12.00");
            assertThat(rows.next()).isFalse();
        }
    }

    @Test
    void wholeValuesAreAnsweredWithTwoPlaces() {
        Reply saved = call(HttpMethod.PUT, path(norte), PRICE_A, table(rates("15", "10", "15", "3", "50.5"), MOTORCYCLE));

        assertThat(saved.status()).isEqualTo(200);
        assertThat(saved.body()).contains("\"firstHourPrice\":10.00", "\"dailyCap\":50.50");
    }

    @Test
    void theTwoNotFoundsAreDifferent() {
        long semTabela = idOf(call(HttpMethod.POST, "/units", PRICE_A, unit("Sem tabela")));

        Reply noTable = call(HttpMethod.GET, path(semTabela), PRICE_A, null);
        Reply noUnit = call(HttpMethod.GET, path(999_999), PRICE_A, null);
        Reply putNoUnit = call(HttpMethod.PUT, path(999_999), PRICE_A, table(CAR, MOTORCYCLE));

        assertThat(noTable.status()).isEqualTo(404);
        assertThat(noTable.body()).contains("\"code\":\"PRICE_TABLE_NOT_FOUND\"");
        assertThat(noUnit.status()).isEqualTo(404);
        assertThat(noUnit.body()).contains("\"code\":\"UNIT_NOT_FOUND\"");
        assertThat(putNoUnit.status()).isEqualTo(404);
        assertThat(putNoUnit.body()).contains("\"code\":\"UNIT_NOT_FOUND\"");
    }

    /** D32: o que a coluna ou o domínio não aceitam precisa dar 400 na entrada, e nunca 500. */
    @Test
    void invalidValuesAre400NeverA500() {
        assertInvalid(table(rates("15", "100000000.00", "15", "3.00", "100000000.00"), MOTORCYCLE),
                "car.firstHourPrice", "de 0,00 a 9.999,99");
        assertInvalid(table(rates("15", "10.005", "15", "3.00", "50.00"), MOTORCYCLE),
                "car.firstHourPrice", "duas casas decimais");
        assertInvalid(table(CAR, rates("15", "5.00", "15", "1.50", "4.99")),
                "motorcycle.dailyCapAtLeastFirstHour", "Teto diário deve ser maior ou igual");
        assertInvalid(table(CAR, rates("15", "5.00", "0", "1.50", "25.00")),
                "motorcycle.fractionMinutes", "de 1 a 1440 minutos");
        assertInvalid("{\"car\":" + CAR + "}", "motorcycle", "Valores da moto são obrigatórios");
        assertInvalid(table("{\"firstHourPrice\":10.00,\"fractionMinutes\":15,\"fractionPrice\":3.00,"
                + "\"dailyCap\":50.00}", MOTORCYCLE), "car.toleranceMinutes", "Tolerância é obrigatória");
    }

    @Test
    void minutesWithDecimalsAreRefusedNotTruncated() {
        Reply reply = call(HttpMethod.PUT, path(norte), PRICE_A, table(rates("15.5", "10.00", "15", "3.00", "50.00"), MOTORCYCLE));

        assertThat(reply.status()).isEqualTo(400);
    }

    /** A última defesa (P6): um INSERT direto, sem a API, com o Teto menor que a primeira hora. */
    @Test
    void theDatabaseItselfRefusesACapBelowTheFirstHour() throws Exception {
        try (Connection db = tenantDatabase(PRICE_A)) {
            assertThatThrownBy(() -> db.createStatement().executeUpdate("""
                    insert into price_table_version (unit_id, valid_from,
                        car_tolerance_minutes, car_first_hour_price, car_fraction_minutes, car_fraction_price, car_daily_cap,
                        motorcycle_tolerance_minutes, motorcycle_first_hour_price, motorcycle_fraction_minutes,
                        motorcycle_fraction_price, motorcycle_daily_cap)
                    values (%d, now(), 15, 10.00, 15, 3.00, 9.99, 15, 5.00, 15, 1.50, 25.00)""".formatted(centro)))
                    .hasMessageContaining("ck_price_table_version_car");
        }
    }

    private void assertInvalid(String body, String field, String message) {
        Reply reply = call(HttpMethod.PUT, path(norte), PRICE_A, body);

        assertThat(reply.status()).as(field).isEqualTo(400);
        assertThat(reply.body()).as(field).contains("\"field\":\"" + field + "\"", message);
    }

    private static String path(long unitId) {
        return "/units/" + unitId + "/price-table";
    }

    private static String table(String car, String motorcycle) {
        return "{\"car\":" + car + ",\"motorcycle\":" + motorcycle + "}";
    }

    private static String rates(String tolerance, String firstHour, String fraction, String fractionPrice,
                                String dailyCap) {
        return ("{\"toleranceMinutes\":%s,\"firstHourPrice\":%s,\"fractionMinutes\":%s,\"fractionPrice\":%s,"
                + "\"dailyCap\":%s}").formatted(tolerance, firstHour, fraction, fractionPrice, dailyCap);
    }

    private static String unit(String name) {
        return "{\"name\":\"%s\",\"address\":\"Rua XV, 100\",\"city\":\"Joinville\",\"state\":\"SC\",\"capacity\":{\"car\":500,\"motorcycle\":500}}".formatted(name);
    }

    private static long idOf(Reply created) {
        assertThat(created.status()).isEqualTo(201);
        return Long.parseLong(created.body().replaceAll("^\\{\"id\":(\\d+),.*", "$1"));
    }
}
