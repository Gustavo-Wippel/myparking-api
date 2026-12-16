package com.myparking.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpMethod;

import java.sql.Connection;
import java.sql.ResultSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
    /**
     * A segunda camada (T4.3, RN-07), com o momento da corrida CONTROLADO, e não sorteado. Uma conexão
     * JDBC faz o papel da "requisição A": grava a Estadia e segura a transação aberta, sem confirmar.
     * <ol>
     *   <li>O Check-in pela API consulta e NÃO enxerga a Estadia de A (READ COMMITTED): a primeira
     *       camada passa, como nos 38 pares duplicados do experimento da T4.2.</li>
     *   <li>O INSERT da API esbarra no índice {@code ux_stay_open_plate} e espera A terminar (o teste
     *       confere a espera no próprio Postgres).</li>
     *   <li>A confirma; o INSERT da API falha com 23505, que vira 409.</li>
     * </ol>
     * Sem o índice, o passo 2 não existe: a API responde 201 e a placa fica com duas Estadias abertas.
     *
     * <p>Por que não disparar várias requisições juntas e contar? Foi a primeira tentativa: dentro do
     * teste, as requisições não se cruzavam de forma confiável, e o teste passava até sem o índice.
     * Um teste de corrida que depende da sorte não prova nada.
     */
    @Test
    void theIndexStopsTheCheckInThatPassedTheQuery() throws Exception {
        try (Connection requestA = tenantDatabase(STAY_A);
             ExecutorService pool = Executors.newSingleThreadExecutor()) {
            requestA.setAutoCommit(false);
            requestA.createStatement().executeUpdate("""
                    insert into stay (unit_id, price_table_version_id, license_plate, brand, model, vehicle_type,
                        check_in_at) values (%d, %d, 'COR1234', 'Fiat', 'Argo', 'CAR', now())"""
                    .formatted(centro, centroTable));

            Future<Reply> requestB = pool.submit(() -> checkIn(centro, "COR1234", "Fiat", "Argo"));
            awaitBlockedOnALockOrDone(requestB);
            requestA.commit();

            Reply reply = requestB.get(30, TimeUnit.SECONDS);
            assertThat(reply.status()).isEqualTo(409);
            assertThat(reply.body()).contains("\"code\":\"STAY_ALREADY_OPEN\"");
        }
        try (Connection db = tenantDatabase(STAY_A);
             ResultSet open = db.createStatement().executeQuery(
                     "select count(*) from stay where license_plate = 'COR1234' and check_out_at is null")) {
            assertThat(open.next()).isTrue();
            assertThat(open.getInt(1)).isEqualTo(1);
        }
    }

    /**
     * Espera a requisição B ficar parada no Postgres esperando uma trava ({@code wait_event_type =
     * 'Lock'}), ou terminar (o que acontece sem o índice: nada a esperar). O login da Empresa enxerga
     * as próprias sessões em {@code pg_stat_activity}.
     */
    private void awaitBlockedOnALockOrDone(Future<Reply> request) throws Exception {
        try (Connection monitor = tenantDatabase(STAY_A)) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!request.isDone() && System.nanoTime() < deadline) {
                try (ResultSet waiting = monitor.createStatement().executeQuery("""
                        select count(*) from pg_stat_activity
                        where datname = current_database() and wait_event_type = 'Lock'""")) {
                    waiting.next();
                    if (waiting.getInt(1) > 0) {
                        return;
                    }
                }
                Thread.sleep(20);
            }
        }
    }

    /** O índice é parcial: só vale para Estadias em aberto. Uma fechada não impede um novo Check-in. */
    @Test
    void theIndexOnlyCoversOpenStays() throws Exception {
        long first = idOf(checkIn(centro, "VOL1234", "Fiat", "Argo"));
        try (Connection db = tenantDatabase(STAY_A)) {
            // O Checkout chega na T4.4; aqui a Estadia é fechada direto no banco.
            db.createStatement().executeUpdate("update stay set check_out_at = check_in_at, amount = 0 where id = " + first);
        }

        assertThat(checkIn(centro, "VOL1234", "Fiat", "Argo").status()).isEqualTo(201);
    }

    // A lotação (plano 005, T3.3; RF-07, RN-02 a RN-04). Uma Unidade por teste: a Ocupação é dela.

    @Test
    void aFullUnitRefusesTheCheckInUntilACheckOutFreesASpot() {
        long pequena = unitWithTable("Pequena", 1, 0, false);
        long inside = idOf(checkIn(pequena, "LOT1A11", "Fiat", "Argo"));

        Reply full = checkIn(pequena, "LOT2B22", "Fiat", "Argo");
        Reply noMotorcycles = checkIn(pequena, "LOT3C33", "Honda", "CG 160");
        Reply samePlate = checkIn(pequena, "LOT1A11", "Fiat", "Argo");

        assertThat(full.status()).isEqualTo(409);
        assertThat(full.body()).contains("\"code\":\"UNIT_FULL\"", "lotada para carros: 1 de 1");
        assertThat(noMotorcycles.body()).as("Capacidade 0: a Unidade não recebe motos")
                .contains("\"code\":\"UNIT_FULL\"", "lotada para motos");
        assertThat(samePlate.body()).as("RN-04: a placa em aberto responde antes da lotação")
                .contains("\"code\":\"STAY_ALREADY_OPEN\"");

        assertThat(call(HttpMethod.POST, "/stays/" + inside + "/checkout", STAY_A, null).status()).isEqualTo(200);
        assertThat(checkIn(pequena, "LOT2B22", "Fiat", "Argo").status()).as("o Checkout liberou a Vaga").isEqualTo(201);
    }

    @Test
    void withThePolicyThatAllowsTheCheckInPassesAboveTheCapacity() throws Exception {
        long flexivel = unitWithTable("Flexível", 1, 0, true);

        assertThat(checkIn(flexivel, "FLX1A11", "Fiat", "Argo").status()).isEqualTo(201);
        assertThat(checkIn(flexivel, "FLX2B22", "Fiat", "Argo").status()).isEqualTo(201);
        try (Connection db = tenantDatabase(STAY_A);
             ResultSet row = db.createStatement().executeQuery(
                     "select capacity, occupancy from unit_capacity where vehicle_type = 'CAR' and unit_id = " + flexivel)) {
            row.next();
            assertThat(row.getInt("capacity")).isEqualTo(1);
            assertThat(row.getInt("occupancy")).isEqualTo(2);
        }
    }

    private long unitWithTable(String name, int cars, int motorcycles, boolean overCapacityAllowed) {
        long unit = idOf(call(HttpMethod.POST, "/units", STAY_A, ("{\"name\":\"%s\",\"address\":\"Rua XV, 100\","
                + "\"city\":\"Joinville\",\"state\":\"SC\",\"capacity\":{\"car\":%d,\"motorcycle\":%d},"
                + "\"overCapacityAllowed\":%s}").formatted(name, cars, motorcycles, overCapacityAllowed)));
        idOf(call(HttpMethod.PUT, "/units/" + unit + "/price-table", STAY_A, table()), 200);
        return unit;
    }

    private Reply checkIn(long unitId, String plate, String brand, String model) {
        return call(HttpMethod.POST, "/units/" + unitId + "/stays", STAY_A,
                "{\"licensePlate\":\"%s\",\"brand\":\"%s\",\"model\":\"%s\"}".formatted(plate, brand, model));
    }

    private static String table() {
        return "{\"car\":" + RATES + ",\"motorcycle\":" + RATES + "}";
    }

    private static String unit(String name) {
        return "{\"name\":\"%s\",\"address\":\"Rua XV, 100\",\"city\":\"Joinville\",\"state\":\"SC\",\"capacity\":{\"car\":500,\"motorcycle\":500}}".formatted(name);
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
