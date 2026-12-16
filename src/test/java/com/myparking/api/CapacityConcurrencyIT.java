package com.myparking.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpMethod;

import java.sql.Connection;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A invariante da Ocupação sob concorrência (plano 005, T3.3; ADR 0023; RF-07, RN-02, RN-03): com
 * Check-ins e Checkouts ao mesmo tempo, o contador termina igual às Estadias em aberto e nunca passa da
 * Capacidade. Sem a trava da linha (o {@code FOR UPDATE}), dois Check-ins leriam a mesma Ocupação, os
 * dois passariam na regra e a Unidade terminaria acima da Capacidade.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CapacityConcurrencyIT extends AbstractIntegrationTest {

    private static final String TENANT = "capacidade-concorrencia";
    private static final int CAPACITY = 10;
    private static final int ALREADY_INSIDE = 5;
    private static final int CHECK_INS = 30;
    private static final String RATES =
            "{\"toleranceMinutes\":15,\"firstHourPrice\":10.00,\"fractionMinutes\":15,\"fractionPrice\":3.00,\"dailyCap\":50.00}";

    private long unit;

    @BeforeAll
    void createTheUnit() {
        createTenant("Capacidade Concorrência", TENANT, "50050050000402");
        unit = idOf(call(HttpMethod.POST, "/units", TENANT, ("{\"name\":\"Centro\",\"address\":\"Rua XV, 100\","
                + "\"city\":\"Joinville\",\"state\":\"SC\",\"capacity\":{\"car\":%d,\"motorcycle\":0}}")
                .formatted(CAPACITY)), 201);
        idOf(call(HttpMethod.PUT, "/units/" + unit + "/price-table", TENANT,
                "{\"car\":" + RATES + ",\"motorcycle\":" + RATES + "}"), 200);
    }

    @Test
    void theOccupancyMatchesTheOpenStaysAndNeverExceedsTheCapacity() throws Exception {
        List<Long> inside = new ArrayList<>();
        for (int i = 0; i < ALREADY_INSIDE; i++) {
            inside.add(idOf(checkIn("DEN%d%s%02d".formatted(i, "A", i)), 201));
        }

        // 30 Check-ins de placas diferentes e os 5 Checkouts, todos largando juntos.
        ExecutorService executor = Executors.newFixedThreadPool(CHECK_INS + ALREADY_INSIDE);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Reply>> checkIns = new ArrayList<>();
        List<Future<Reply>> checkOuts = new ArrayList<>();
        for (int i = 0; i < CHECK_INS; i++) {
            String plate = "CON%d%s%02d".formatted(i % 10, (char) ('A' + i / 10), i);
            checkIns.add(executor.submit(together(start, () -> checkIn(plate))));
        }
        for (long stay : inside) {
            checkOuts.add(executor.submit(together(start,
                    () -> call(HttpMethod.POST, "/stays/" + stay + "/checkout", TENANT, null))));
        }
        start.countDown();

        int accepted = 0;
        for (Future<Reply> checkIn : checkIns) {
            Reply reply = checkIn.get(60, TimeUnit.SECONDS);
            assertThat(reply.status()).as(reply.body()).isIn(201, 409);
            if (reply.status() == 201) {
                accepted++;
            } else {
                assertThat(reply.body()).contains("\"code\":\"UNIT_FULL\"");
            }
        }
        for (Future<Reply> checkOut : checkOuts) {
            assertThat(checkOut.get(60, TimeUnit.SECONDS).status()).isEqualTo(200);
        }
        executor.shutdown();

        int open = count("select count(*) from stay where check_out_at is null and unit_id = " + unit);
        int occupancy = count("select occupancy from unit_capacity where vehicle_type = 'CAR' and unit_id = " + unit);
        assertThat(occupancy).as("o contador é igual às Estadias em aberto").isEqualTo(open);
        assertThat(open).as("nunca acima da Capacidade").isLessThanOrEqualTo(CAPACITY);
        // Pelo menos as 5 Vagas livres do começo foram ocupadas; no máximo, também as 5 liberadas.
        assertThat(accepted).isBetween(CAPACITY - ALREADY_INSIDE, CAPACITY);
        assertThat(open).isEqualTo(accepted);
    }

    private static Callable<Reply> together(CountDownLatch start, Callable<Reply> request) {
        return () -> {
            start.await();
            return request.call();
        };
    }

    private Reply checkIn(String plate) {
        return call(HttpMethod.POST, "/units/" + unit + "/stays", TENANT,
                "{\"licensePlate\":\"" + plate + "\",\"brand\":\"Fiat\",\"model\":\"Argo\"}");
    }

    private int count(String sql) throws Exception {
        try (Connection db = tenantDatabase(TENANT); ResultSet row = db.createStatement().executeQuery(sql)) {
            row.next();
            return row.getInt(1);
        }
    }

    private static long idOf(Reply reply, int status) {
        assertThat(reply.status()).as(reply.body()).isEqualTo(status);
        Matcher id = Pattern.compile("^\\{\"id\":(\\d+),").matcher(reply.body());
        assertThat(id.find()).isTrue();
        return Long.parseLong(id.group(1));
    }
}
