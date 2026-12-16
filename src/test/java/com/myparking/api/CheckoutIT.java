package com.myparking.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpMethod;

import java.sql.Connection;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * O Checkout na API de verdade (plano 002, T4.4; RF-07, RN-09, RN-12, RN-14, RN-18, D30, ADR 0010).
 *
 * <p>O relógio da API é o real, então uma Estadia criada agora tem duração de segundos (dentro da
 * Tolerância). Para cobrar horas, o teste recua o {@code check_in_at} direto no banco.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CheckoutIT extends AbstractIntegrationTest {

    private static final String CHECKOUT_A = "checkout-a";
    private static final String CAR =
            "{\"toleranceMinutes\":15,\"firstHourPrice\":10.00,\"fractionMinutes\":15,\"fractionPrice\":3.00,\"dailyCap\":50.00}";
    private static final String MOTORCYCLE =
            "{\"toleranceMinutes\":15,\"firstHourPrice\":5.00,\"fractionMinutes\":15,\"fractionPrice\":1.50,\"dailyCap\":25.00}";

    private long centro;

    @BeforeAll
    void createTenantUnitAndTable() {
        createTenant("Checkout A", CHECKOUT_A, "66777888000181");
        centro = idOf(call(HttpMethod.POST, "/units", CHECKOUT_A,
                "{\"name\":\"Centro\",\"address\":\"Rua XV, 100\",\"city\":\"Joinville\",\"state\":\"SC\",\"capacity\":{\"car\":500,\"motorcycle\":500}}"), 201);
        idOf(call(HttpMethod.PUT, "/units/" + centro + "/price-table", CHECKOUT_A, table(CAR, MOTORCYCLE)), 200);
    }

    /** RN-09 e RN-12: cobra 2h20 pela tabela da ENTRADA, mesmo com uma tabela mais cara depois. */
    @Test
    void checkOutChargesTheTableOfTheCheckInEvenAfterAPriceChange() throws Exception {
        long car = checkIn("CAR1234", "Fiat", "Argo");
        long moto = checkIn("MOT1A23", "Honda", "CG 160");
        moveCheckInBack(car, Duration.ofMinutes(140));
        moveCheckInBack(moto, Duration.ofMinutes(140));
        String pricier = CAR.replace("10.00", "99.00").replace("50.00", "500.00");
        idOf(call(HttpMethod.PUT, "/units/" + centro + "/price-table", CHECKOUT_A, table(pricier, pricier)), 200);

        Reply carOut = checkOut(car);
        Reply motoOut = checkOut(moto);

        assertThat(carOut.status()).isEqualTo(200);
        assertThat(carOut.body()).contains("\"amount\":28.00", "\"checkOutAt\":\"20"); // 10 + 6 × 3
        assertThat(motoOut.body()).contains("\"amount\":14.00");                      // 5 + 6 × 1,50
        assertThat(call(HttpMethod.GET, "/stays/" + car, CHECKOUT_A, null).body()).isEqualTo(carOut.body());
        restorePrices();
    }

    @Test
    void aSecondCheckOutIs409AndTheFirstValuesStay() {
        long stay = checkIn("DUA1234", "Fiat", "Argo");
        Reply first = checkOut(stay);

        Reply second = checkOut(stay);

        assertThat(first.status()).isEqualTo(200);
        assertThat(first.body()).contains("\"amount\":0.00"); // segundos: dentro da Tolerância
        assertThat(second.status()).isEqualTo(409);
        assertThat(second.body()).contains("\"code\":\"STAY_ALREADY_CLOSED\"");
        assertThat(call(HttpMethod.GET, "/stays/" + stay, CHECKOUT_A, null).body()).isEqualTo(first.body());
    }

    /**
     * Dois Checkouts juntos, com o momento controlado (como na T4.3): uma conexão JDBC faz o papel do
     * primeiro Checkout, trava a linha com {@code FOR UPDATE}, encerra a Estadia e segura a transação.
     * O Checkout pela API espera a trava; quando o primeiro confirma, ele relê a Estadia JÁ encerrada
     * (o Postgres relê a linha depois da espera) e recebe 409. Ninguém cobra duas vezes.
     */
    @Test
    void theSecondOfTwoSimultaneousCheckOutsWaitsAndSeesTheStayClosed() throws Exception {
        long stay = checkIn("SIM1234", "Fiat", "Argo");
        // A conexão vem DEPOIS do executor: o try fecha na ordem inversa, então a trava é liberada antes
        // de o executor esperar a requisição. Na ordem contrária, um teste que falhasse com a requisição
        // presa na trava ficaria esperando para sempre (visto na mutação sem o @Lock).
        try (ExecutorService pool = Executors.newSingleThreadExecutor();
             Connection first = tenantDatabase(CHECKOUT_A)) {
            first.setAutoCommit(false);
            first.createStatement().executeQuery("select id from stay where id = " + stay + " for update").close();
            first.createStatement().executeUpdate(
                    "update stay set check_out_at = now(), amount = 0 where id = " + stay);

            Future<Reply> second = pool.submit(() -> checkOut(stay));
            awaitBlockedOnALockOrDone(second);
            assertThat(second.isDone()).as("o segundo Checkout precisa esperar a trava").isFalse();
            first.commit();

            Reply reply = second.get(30, TimeUnit.SECONDS);
            assertThat(reply.status()).isEqualTo(409);
            assertThat(reply.body()).contains("\"code\":\"STAY_ALREADY_CLOSED\"");
        }
    }

    /** D30: com a linha travada por outra transação, o Checkout desiste em cerca de 3 s, e não espera para sempre. */
    @Test
    void aLockHeldForTooLongAnswersStayBusyInAboutThreeSeconds() throws Exception {
        long stay = checkIn("TRA1234", "Fiat", "Argo");
        try (ExecutorService pool = Executors.newSingleThreadExecutor();
             Connection holder = tenantDatabase(CHECKOUT_A)) { // fecha antes do executor: ver acima
            holder.setAutoCommit(false);
            holder.createStatement().executeQuery("select id from stay where id = " + stay + " for update").close();

            long start = System.nanoTime();
            Future<Reply> checkout = pool.submit(() -> checkOut(stay));
            Reply reply = checkout.get(10, TimeUnit.SECONDS); // sem o limite, ficaria preso aqui
            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
            holder.rollback();

            assertThat(reply.status()).isEqualTo(409);
            assertThat(reply.body()).contains("\"code\":\"STAY_BUSY\"");
            assertThat(elapsed).isBetween(Duration.ofMillis(2500), Duration.ofSeconds(8));
        }
        assertThat(checkOut(stay).status()).as("livre de novo, o Checkout funciona").isEqualTo(200);
    }

    @Test
    void checkOutOfAStayThatDoesNotExistIs404() {
        Reply missing = checkOut(999_999);

        assertThat(missing.status()).isEqualTo(404);
        assertThat(missing.body()).contains("\"code\":\"STAY_NOT_FOUND\"");
    }

    private void moveCheckInBack(long stay, Duration by) throws Exception {
        try (Connection db = tenantDatabase(CHECKOUT_A)) {
            db.createStatement().executeUpdate("update stay set check_in_at = check_in_at - interval '"
                    + by.toSeconds() + " seconds' where id = " + stay);
        }
    }

    private void restorePrices() {
        idOf(call(HttpMethod.PUT, "/units/" + centro + "/price-table", CHECKOUT_A, table(CAR, MOTORCYCLE)), 200);
    }

    /** Espera a requisição ficar parada no Postgres esperando uma trava, ou terminar. */
    private void awaitBlockedOnALockOrDone(Future<Reply> request) throws Exception {
        try (Connection monitor = tenantDatabase(CHECKOUT_A)) {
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

    private long checkIn(String plate, String brand, String model) {
        return idOf(call(HttpMethod.POST, "/units/" + centro + "/stays", CHECKOUT_A,
                "{\"licensePlate\":\"%s\",\"brand\":\"%s\",\"model\":\"%s\"}".formatted(plate, brand, model)), 201);
    }

    private Reply checkOut(long stay) {
        return call(HttpMethod.POST, "/stays/" + stay + "/checkout", CHECKOUT_A, null);
    }

    private static String table(String car, String motorcycle) {
        return "{\"car\":" + car + ",\"motorcycle\":" + motorcycle + "}";
    }

    private static long idOf(Reply reply, int status) {
        assertThat(reply.status()).as(reply.body()).isEqualTo(status);
        Matcher id = Pattern.compile("^\\{\"id\":(\\d+),").matcher(reply.body());
        assertThat(id.find()).isTrue();
        return Long.parseLong(id.group(1));
    }
}
