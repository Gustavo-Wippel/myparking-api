package com.myparking.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpMethod;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * O Operador e as suas Unidades (T5.4; RF-10, RN-15): ele vê e opera só as atribuídas; o resto responde
 * {@code 404} com o mesmo corpo de uma Unidade ou Estadia inexistente (a autorização por dado, o BOLA do
 * OWASP).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OperatorUnitsIT extends AbstractIntegrationTest {

    private static final String TENANT = "operador-unidades";
    private static final String PASSWORD = "Senha Do Operador 2026!";
    private static final Pattern LINK = Pattern.compile("#token=([A-Za-z0-9_-]{43})");
    private static final String NONEXISTENT = "999999";
    private static final String TABLE = "{\"car\":%s,\"motorcycle\":%s}".formatted(
            "{\"toleranceMinutes\":15,\"firstHourPrice\":10.00,\"fractionMinutes\":15,\"fractionPrice\":3.00,\"dailyCap\":50.00}",
            "{\"toleranceMinutes\":15,\"firstHourPrice\":5.00,\"fractionMinutes\":15,\"fractionPrice\":1.50,\"dailyCap\":25.00}");

    private String centro;
    private String norte;

    @BeforeAll
    void createTheTenantAndTheUnits() {
        createTenant("Operador e Unidades", TENANT, "57957957000148");
        centro = numericId(manager(HttpMethod.POST, "/units", unit("Centro")));
        norte = numericId(manager(HttpMethod.POST, "/units", unit("Norte")));
        for (String unit : new String[]{centro, norte}) {
            assertThat(manager(HttpMethod.PUT, "/units/" + unit + "/price-table", TABLE).status()).isEqualTo(200);
        }
    }

    @Test
    void withoutUnitsTheOperatorEntersButTheListsAreEmpty() {
        Operator operator = newOperator();

        assertThat(callAs(operator, HttpMethod.GET, "/units", null).body()).isEqualTo("[]");
        assertThat(callAs(operator, HttpMethod.GET, "/units/occupancy", null).body()).isEqualTo("[]");
        assertThat(problem(callAs(operator, HttpMethod.GET, "/units/" + centro, null)))
                .as("a Unidade alheia, como a inexistente")
                .isEqualTo(problem(callAs(operator, HttpMethod.GET, "/units/" + NONEXISTENT, null)));
    }

    @Test
    void theOperatorSeesAndWorksOnlyOnHisUnits() {
        Operator operator = newOperator();
        assign(operator, centro);
        String foreignStay = numericId(manager(HttpMethod.POST, "/units/" + norte + "/stays", vehicle()));

        assertThat(callAs(operator, HttpMethod.GET, "/units", null).body()).contains("\"name\":\"Centro\"")
                .doesNotContain("Norte");
        assertThat(callAs(operator, HttpMethod.GET, "/units/occupancy", null).body())
                .as("as Vagas também só das Unidades dele (plano 005, RN-07)")
                .contains("\"name\":\"Centro\"").doesNotContain("Norte");
        Reply missingUnit = callAs(operator, HttpMethod.GET, "/units/" + NONEXISTENT, null);
        assertThat(problem(missingUnit)).contains("UNIT_NOT_FOUND");
        for (String route : new String[]{"/units/" + norte, "/units/" + norte + "/price-table", "/units/" + norte + "/stays"}) {
            assertThat(problem(callAs(operator, HttpMethod.GET, route, null))).as(route).isEqualTo(problem(missingUnit));
        }
        assertThat(problem(callAs(operator, HttpMethod.POST, "/units/" + norte + "/stays", vehicle())))
                .as("check-in na alheia").isEqualTo(problem(missingUnit));

        Reply missingStay = callAs(operator, HttpMethod.GET, "/stays/" + NONEXISTENT, null);
        assertThat(problem(missingStay)).contains("STAY_NOT_FOUND");
        assertThat(problem(callAs(operator, HttpMethod.GET, "/stays/" + foreignStay, null))).isEqualTo(problem(missingStay));
        assertThat(problem(callAs(operator, HttpMethod.POST, "/stays/" + foreignStay + "/checkout", null)))
                .as("checkout na alheia").isEqualTo(problem(missingStay));
        assertThat(manager(HttpMethod.POST, "/stays/" + foreignStay + "/checkout", null).status())
                .as("a Estadia alheia continuou aberta").isEqualTo(200);

        String mine = numericId(callAs(operator, HttpMethod.POST, "/units/" + centro + "/stays", vehicle()));
        assertThat(callAs(operator, HttpMethod.GET, "/units/" + centro + "/price-table", null).status()).isEqualTo(200);
        assertThat(callAs(operator, HttpMethod.GET, "/units/" + centro + "/stays", null).body()).contains("\"id\":" + mine);
        assertThat(callAs(operator, HttpMethod.POST, "/stays/" + mine + "/checkout", null).status()).isEqualTo(200);
    }

    @Test
    void theNextRequestAlreadySeesTheChangeWithoutANewLogin() {
        Operator operator = newOperator();
        assign(operator, centro);
        assertThat(callAs(operator, HttpMethod.GET, "/units/" + centro, null).status()).isEqualTo(200);

        assign(operator);
        assertThat(callAs(operator, HttpMethod.GET, "/units/" + centro, null).status()).isEqualTo(404);

        assign(operator, norte, centro);
        assertThat(callAs(operator, HttpMethod.GET, "/units", null).body()).contains("Centro", "Norte");
    }

    @Test
    void theAssignmentRules() {
        Operator operator = newOperator();

        Reply assigned = manager(HttpMethod.PUT, "/users/" + operator.id() + "/units",
                "{\"unitIds\":[%s,%s,%s]}".formatted(norte, centro, norte));
        assertThat(assigned.status()).isEqualTo(200);
        assertThat(assigned.body()).as("sem repetição, em ordem")
                .isEqualTo("{\"unitIds\":[%s,%s]}".formatted(Math.min(Long.parseLong(centro), Long.parseLong(norte)),
                        Math.max(Long.parseLong(centro), Long.parseLong(norte))));
        assertThat(manager(HttpMethod.GET, "/users", null).body()).contains("\"unitIds\":[" + centro + "," + norte + "]");

        Reply unknown = manager(HttpMethod.PUT, "/users/" + operator.id() + "/units", "{\"unitIds\":[" + NONEXISTENT + "]}");
        assertThat(unknown.status()).isEqualTo(404);
        assertThat(unknown.body()).contains("UNIT_NOT_FOUND");
        assertThat(callAs(operator, HttpMethod.GET, "/units", null).body()).as("nada mudou").contains("Centro", "Norte");

        assertThat(manager(HttpMethod.PUT, "/users/" + operator.id() + "/units", "{}").status()).isEqualTo(400);

        String consultant = register("CONSULTANT");
        Reply toConsultant = manager(HttpMethod.PUT, "/users/" + consultant + "/units", "{\"unitIds\":[" + centro + "]}");
        assertThat(toConsultant.status()).isEqualTo(409);
        assertThat(toConsultant.body()).contains("UNITS_ONLY_FOR_OPERATORS");
        assertThat(manager(HttpMethod.PUT, "/users/" + UUID.randomUUID() + "/units", "{\"unitIds\":[]}").status())
                .isEqualTo(404);
    }

    @Test
    void aRoleChangeTakesTheUnitsAwaySoNothingOldComesBack() {
        Operator operator = newOperator();
        assign(operator, centro);

        assertThat(manager(HttpMethod.PUT, "/users/" + operator.id() + "/role", "{\"role\":\"CONSULTANT\"}").status())
                .isEqualTo(200);
        Reply back = manager(HttpMethod.PUT, "/users/" + operator.id() + "/role", "{\"role\":\"OPERATOR\"}");

        assertThat(back.status()).isEqualTo(200);
        assertThat(back.body()).contains("\"role\":\"OPERATOR\"", "\"unitIds\":[]");
        Operator again = new Operator(operator.id(), operator.email(), login(operator.email(), PASSWORD));
        assertThat(callAs(again, HttpMethod.GET, "/units", null).body()).isEqualTo("[]");
    }

    /** Um Operador com o Convite aceito e uma Sessão. */
    private Operator newOperator() {
        String email = "operador-" + UUID.randomUUID() + "@unidades.test";
        String id = registerWith(email, "OPERATOR");
        Matcher link = LINK.matcher(lastMailTo(email));
        assertThat(link.find()).isTrue();
        assertThat(call(HttpMethod.POST, "/auth/password-reset/confirm", null,
                "{\"token\":\"%s\",\"password\":\"%s\"}".formatted(link.group(1), PASSWORD)).status()).isEqualTo(204);
        return new Operator(id, email, login(email, PASSWORD));
    }

    private String register(String role) {
        return registerWith(role.toLowerCase() + "-" + UUID.randomUUID() + "@unidades.test", role);
    }

    private String registerWith(String email, String role) {
        Reply created = manager(HttpMethod.POST, "/users",
                "{\"name\":\"Pessoa\",\"email\":\"%s\",\"role\":\"%s\"}".formatted(email, role));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        return created.body().replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
    }

    private void assign(Operator operator, String... units) {
        Reply reply = manager(HttpMethod.PUT, "/users/" + operator.id() + "/units",
                "{\"unitIds\":[" + String.join(",", units) + "]}");
        assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    }

    private Reply manager(HttpMethod method, String path, String json) {
        return call(method, path, TENANT, json);
    }

    /** O corpo do erro sem o que muda a cada requisição ({@code instance} e {@code requestId}). */
    private static String problem(Reply reply) {
        return reply.status() + " " + reply.body().replaceAll(",?\"(instance|requestId)\":\"[^\"]*\"", "");
    }

    private static String unit(String name) {
        return "{\"name\":\"%s\",\"address\":\"Rua XV, 100\",\"city\":\"Joinville\",\"state\":\"SC\",\"capacity\":{\"car\":500,\"motorcycle\":500}}".formatted(name);
    }

    private static String vehicle() {
        String letters = UUID.randomUUID().toString().replaceAll("[^a-f]", "").toUpperCase() + "XYZ";
        return "{\"licensePlate\":\"%s%04d\",\"brand\":\"Fiat\",\"model\":\"Argo\"}"
                .formatted(letters.substring(0, 3), (int) (Math.random() * 10_000));
    }

    private static String numericId(Reply created) {
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        return created.body().replaceAll("^\\{\"id\":(\\d+),.*", "$1");
    }

    private record Operator(String id, String email, Login session) {
    }

    /** Uma chamada com a Sessão do Operador. */
    private Reply callAs(Operator operator, HttpMethod method, String path, String json) {
        return call(method, path, null, json, operator.session().headers());
    }
}
