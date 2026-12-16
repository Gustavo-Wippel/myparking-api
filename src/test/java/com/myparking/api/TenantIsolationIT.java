package com.myparking.api;

import com.myparking.api.platform.TenantConnectionView;
import com.myparking.api.tenancy.TenantRegistry;
import com.myparking.api.tenancy.crypto.CredentialCipher;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.util.Base64;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A prova de isolamento entre Empresas (plano 001 T6.1, RN-05, RN-08; o domínio do estacionamento na
 * T5.1 do plano 002): duas Empresas criadas pelo {@code POST /platform/tenants} real (banco, login,
 * migrations e senha cifrada, como em produção), sobre a infraestrutura de {@link AbstractIntegrationTest}.
 *
 * <p>Com o Tomcat de uma thread só (configurado na base), toda requisição roda na MESMA thread: se o
 * {@code TenantContext} não for limpo, a requisição seguinte o herda, e o teste 2 falha.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TenantIsolationIT extends AbstractIntegrationTest {

    @Autowired
    private TenantRegistry registry;

    @Autowired
    private CredentialCipher cipher;

    private static final String RATES =
            "{\"toleranceMinutes\":15,\"firstHourPrice\":10.00,\"fractionMinutes\":15,\"fractionPrice\":3.00,\"dailyCap\":50.00}";

    /** A primeira Unidade e a primeira Estadia de cada Empresa: o mesmo id nos dois bancos (D29). */
    private long unitId;
    private long stayId;
    /** Uma Unidade que só a iso-a tem: na iso-b, esse id não existe. */
    private long onlyInA;

    @BeforeAll
    void createTwoTenantsThroughTheRealFlow() {
        createTenant("Isolamento A", "iso-a", "11222333000181");
        createTenant("Isolamento B", "iso-b", "11222333009138");

        long centro = createUnitWithTable("iso-a", "Centro");
        long norte = createUnitWithTable("iso-b", "Norte");
        long stayOfA = checkIn("iso-a", centro, "ISO1A11");
        long stayOfB = checkIn("iso-b", norte, "ISO1B22");
        onlyInA = idOf(call(HttpMethod.POST, "/units", "iso-a", unit("Só da A", "Rua A, 1")), 201);

        // A premissa da classe: sem ids repetidos, os testes abaixo não provariam nada.
        assertThat(norte).as("a Unidade de cada Empresa tem o mesmo id").isEqualTo(centro);
        assertThat(stayOfB).as("a Estadia de cada Empresa tem o mesmo id").isEqualTo(stayOfA);
        unitId = centro;
        stayId = stayOfA;
    }

    @Test
    void eachTenantReadsOnlyItsOwnDatabase() {
        // Alternando, na mesma thread: o slug vem da tenant_metadata, lida DENTRO do banco de cada uma.
        for (int i = 0; i < 20; i++) {
            String slug = i % 2 == 0 ? "iso-a" : "iso-b";
            Reply reply = call(HttpMethod.GET, "/tenant/info", slug, null);

            assertThat(reply.status()).isEqualTo(200);
            assertThat(reply.body()).as("requisição %d", i).contains("\"tenantSlug\":\"" + slug + "\"");
        }
    }

    @Test
    void aRequestNeverInheritsTheTenantOfThePreviousOne() {
        String before = call(HttpMethod.GET, "/platform/test/tenant-context", null, null).body();

        assertThat(call(HttpMethod.GET, "/tenant/info", "iso-a", null).status()).isEqualTo(200);
        Reply withoutTenant = call(HttpMethod.GET, "/tenant/info", null, null, platformSession());
        String after = call(HttpMethod.GET, "/platform/test/tenant-context", null, null).body();

        assertThat(withoutTenant.status()).isEqualTo(400);
        assertThat(withoutTenant.body()).contains("\"code\":\"TENANT_REQUIRED\"");
        assertThat(threadOf(after)).as("a mesma thread do Tomcat, reaproveitada").isEqualTo(threadOf(before));
        assertThat(after).as("nada herdado da requisição da iso-a").endsWith("|nenhuma");
    }

    @Test
    void theLoginOfOneTenantCannotEnterTheDatabaseOfAnother() throws Exception {
        TenantConnectionView a = registry.findConnection("iso-a").orElseThrow();
        TenantConnectionView b = registry.findConnection("iso-b").orElseThrow();
        String passwordOfA = cipher.decrypt(a.dbPasswordEncrypted(), a.slug());

        // Controle: o login da A entra no banco da A (a senha é boa).
        try (Connection own = DriverManager.getConnection(a.jdbcUrl(), a.dbUsername(), passwordOfA);
             ResultSet result = own.createStatement().executeQuery("select tenant_slug from tenant_metadata")) {
            assertThat(result.next()).isTrue();
            assertThat(result.getString(1)).isEqualTo("iso-a");
        }
        // O mesmo login, a mesma senha, no banco da B: o Postgres recusa (REVOKE CONNECT, ADR 0004).
        assertThatThrownBy(() -> DriverManager.getConnection(b.jdbcUrl(), a.dbUsername(), passwordOfA).close())
                .hasMessageContaining("permission denied for database \"" + b.dbName() + "\"");
    }

    @Test
    void platformResponsesCarryNoCredentialsNorOperationalData() {
        Reply list = call(HttpMethod.GET, "/platform/tenants", null, null);
        String id = firstMatch(list.body(), "\"id\":\"([^\"]+)\",\"slug\":\"iso-a\"");
        Reply detail = call(HttpMethod.GET, "/platform/tenants/" + id, null, null);

        for (Reply reply : new Reply[]{list, detail}) {
            assertThat(reply.status()).isEqualTo(200);
            assertThat(reply.body().toLowerCase())
                    .doesNotContain("password")          // nem a senha cifrada
                    .doesNotContain("parking_iso")       // nem banco ou login da Empresa
                    .doesNotContain("provisionedat");    // nada lido do banco da Empresa (RN-05)
        }
    }

    /*
     * O domínio do estacionamento (plano 002 T5.1). Os cenários seguem a estratégia de Dimoski,
     * Koteska e Mishev (CEUR-WS, vol. 4077, 2025) para isolamento nas operações de CRUD: ler o próprio
     * registro, listar só os próprios, criar na Empresa certa, alterar o registro certo. Como os bancos
     * são separados, os ids se repetem, e é isso que dá força ao teste: o mesmo id pede o registro de
     * Empresas diferentes, e só o roteamento decide qual deles volta.
     */

    @Test
    void theSameUnitIdReadsTheUnitOfEachTenant() {
        Reply ofA = call(HttpMethod.GET, "/units/" + unitId, "iso-a", null);
        Reply ofB = call(HttpMethod.GET, "/units/" + unitId, "iso-b", null);

        assertThat(ofA.status()).isEqualTo(200);
        assertThat(ofA.body()).contains("\"name\":\"Centro\"");
        assertThat(ofB.status()).isEqualTo(200);
        assertThat(ofB.body()).contains("\"name\":\"Norte\"");
    }

    @Test
    void eachTenantListsOnlyItsOwnUnits() {
        String ofB = call(HttpMethod.GET, "/units", "iso-b", null).body();

        assertThat(ofB).contains("\"name\":\"Norte\"").doesNotContain("Centro", "Só da A");
    }

    /**
     * Um id que só existe na outra Empresa recebe a MESMA resposta de um id que não existe em lugar
     * nenhum (OWASP, BOLA): a resposta não pode nem confirmar que o id existe em outro lugar.
     */
    @Test
    void anIdThatOnlyExistsInTheOtherTenantIsIndistinguishableFromAMissingOne() {
        Reply ofOtherTenant = call(HttpMethod.GET, "/units/" + onlyInA, "iso-b", null);
        Reply missing = call(HttpMethod.GET, "/units/999999", "iso-b", null);

        assertThat(ofOtherTenant.status()).isEqualTo(404);
        assertThat(withoutRequestAndPath(ofOtherTenant.body())).isEqualTo(withoutRequestAndPath(missing.body()));
    }

    /**
     * Editar a Unidade da iso-a não toca na Unidade de mesmo id da iso-b. Só o endereço muda (o nome
     * fica "Centro"), para não atrapalhar o teste de leitura, que pode rodar antes ou depois deste.
     */
    @Test
    void editingAUnitDoesNotTouchTheSameIdInTheOtherTenant() {
        String before = call(HttpMethod.GET, "/units/" + unitId, "iso-b", null).body();

        Reply edited = call(HttpMethod.PUT, "/units/" + unitId, "iso-a", unit("Centro", "Rua Nova, 200"));

        assertThat(edited.status()).isEqualTo(200);
        assertThat(edited.body()).contains("\"address\":\"Rua Nova, 200\"");
        assertThat(call(HttpMethod.GET, "/units/" + unitId, "iso-b", null).body()).isEqualTo(before);
    }

    /** Criar: o Check-in grava no banco da Empresa da requisição, conferido no próprio banco. */
    @Test
    void aCheckInIsSavedInTheTenantOfTheRequestOnly() throws Exception {
        long stay = checkIn("iso-a", unitId, "ISO2A33");

        assertThat(call(HttpMethod.GET, "/units/" + unitId + "/stays", "iso-a", null).body())
                .contains("{\"id\":" + stay + ",");
        assertThat(call(HttpMethod.GET, "/units/" + unitId + "/stays", "iso-b", null).body())
                .doesNotContain("ISO2A33");
        assertThat(staysWithPlate("iso-a", "ISO2A33")).isEqualTo(1);
        assertThat(staysWithPlate("iso-b", "ISO2A33")).isZero();
    }

    /**
     * Restrições únicas valem dentro da Empresa (o segundo grupo de cenários do artigo): a mesma placa
     * pode estar em aberto numa Unidade de cada Empresa, sem {@code 409 STAY_ALREADY_OPEN}.
     */
    @Test
    void theSamePlateCanBeOpenInBothTenants() {
        Reply inA = call(HttpMethod.POST, "/units/" + unitId + "/stays", "iso-a", stay("ISO3C44"));
        Reply inB = call(HttpMethod.POST, "/units/" + unitId + "/stays", "iso-b", stay("ISO3C44"));

        assertThat(inA.status()).isEqualTo(201);
        assertThat(inB.status()).as(inB.body()).isEqualTo(201);
    }

    /** Alterar o estado: o Checkout da Estadia da iso-a não encerra a Estadia de mesmo id da iso-b. */
    @Test
    void aCheckOutDoesNotCloseTheStayWithTheSameIdInTheOtherTenant() {
        Reply closed = call(HttpMethod.POST, "/stays/" + stayId + "/checkout", "iso-a", null);
        Reply ofB = call(HttpMethod.GET, "/stays/" + stayId, "iso-b", null);

        assertThat(closed.status()).isEqualTo(200);
        assertThat(closed.body()).contains("\"licensePlate\":\"ISO1A11\"").doesNotContain("\"amount\":null");
        assertThat(ofB.body()).contains("\"licensePlate\":\"ISO1B22\"", "\"checkOutAt\":null", "\"amount\":null");
    }

    // ---- O isolamento com o token (plano 003, T6.3; ADR 0011): a Empresa vem só da claim assinada. ----

    /**
     * O header antigo, mandado de propósito, não muda nada: a Empresa é a da Sessão. Se o resolver voltasse a
     * ler o header (a mutação da T6.3), este teste falharia.
     */
    @Test
    void aSessionOfIsoAWithTheHeaderOfIsoBStaysInIsoA() {
        Login managerOfA = login(managerEmail("iso-a"), MANAGER_PASSWORD);
        Consumer<HttpHeaders> withHeaderOfB = headers -> {
            managerOfA.headers().accept(headers);
            headers.set("X-Tenant-ID", "iso-b");
        };

        assertThat(call(HttpMethod.GET, "/tenant/info", null, null, withHeaderOfB).body())
                .contains("\"tenantSlug\":\"iso-a\"");
        assertThat(call(HttpMethod.GET, "/units", null, null, withHeaderOfB).body())
                .contains("\"name\":\"Centro\"").doesNotContain("\"name\":\"Norte\"");
        Reply written = call(HttpMethod.POST, "/units", null, unit("Escrita com header da B", "Rua C, 3"), withHeaderOfB);
        assertThat(written.status()).isEqualTo(201);
        assertThat(call(HttpMethod.GET, "/units", "iso-b", null).body())
                .as("nada foi gravado na iso-b").doesNotContain("Escrita com header da B");
    }

    /**
     * Um JWT da iso-a com a claim {@code tenant} trocada para iso-b, mantendo a assinatura original (o ataque
     * de adulteração de claim do OWASP WSTG): a assinatura não confere mais, e a resposta é {@code 401}.
     */
    @Test
    void aTokenOfIsoAWithTheTenantClaimChangedToIsoBIsRefused() {
        String cookie = login(managerEmail("iso-a"), MANAGER_PASSWORD).sessionCookie();
        String[] parts = cookie.substring(cookie.indexOf('=') + 1).split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        String forgedPayload = payload.replace("\"tenant\":\"iso-a\"", "\"tenant\":\"iso-b\"");
        assertThat(forgedPayload).as("a claim existe e foi trocada").isNotEqualTo(payload);
        String forged = "__Host-session=" + parts[0] + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(forgedPayload.getBytes(StandardCharsets.UTF_8))
                + "." + parts[2];

        Reply reply = call(HttpMethod.GET, "/units", null, null, withCookie(forged));

        assertThat(reply.status()).isEqualTo(401);
        assertThat(reply.body()).doesNotContain("Norte");
    }

    /** O Gestor da iso-a não alcança os Usuários da iso-b: o id de lá é, aqui, um Usuário que não existe. */
    @Test
    void aManagerOfIsoACannotReachTheUsersOfIsoB() {
        String email = "operador-b-" + System.nanoTime() + "@iso.test";
        Reply created = call(HttpMethod.POST, "/users", "iso-b",
                "{\"name\":\"Operador da B\",\"email\":\"%s\",\"role\":\"OPERATOR\"}".formatted(email));
        assertThat(created.status()).isEqualTo(201);
        String idInB = firstMatch(created.body(), "\"id\":\"([^\"]+)\"");

        Reply[] attempts = {
                call(HttpMethod.POST, "/users/" + idInB + "/invitation", "iso-a", null),
                call(HttpMethod.PUT, "/users/" + idInB + "/role", "iso-a", "{\"role\":\"CONSULTANT\"}"),
                call(HttpMethod.PUT, "/users/" + idInB + "/units", "iso-a", "{\"unitIds\":[]}"),
                call(HttpMethod.DELETE, "/users/" + idInB + "/membership", "iso-a", null)};

        for (Reply attempt : attempts) {
            assertThat(attempt.status()).isEqualTo(404);
            assertThat(attempt.body()).contains("USER_NOT_FOUND");
        }
        assertThat(call(HttpMethod.GET, "/users", "iso-a", null).body()).doesNotContain(email);
        assertThat(call(HttpMethod.GET, "/users", "iso-b", null).body()).as("na iso-b, nada mudou")
                .containsPattern(Pattern.quote(email) + "\",\"role\":\"OPERATOR\",\"active\":true");
    }

    /** O Consultor com as duas Empresas só enxerga a da Sessão; a outra exige um novo login (RN-06). */
    @Test
    void aConsultantWithBothTenantsOnlySeesTheTenantOfTheSession() {
        String email = "consultor-iso-" + System.nanoTime() + "@iso.test";
        String password = "Senha Do Consultor 2026!";
        assertThat(call(HttpMethod.POST, "/users", "iso-a",
                "{\"name\":\"Consultor\",\"email\":\"%s\",\"role\":\"CONSULTANT\"}".formatted(email)).status()).isEqualTo(201);
        String token = firstMatch(lastMailTo(email), "#token=([A-Za-z0-9_-]{43})");
        assertThat(call(HttpMethod.POST, "/auth/password-reset/confirm", null,
                "{\"token\":\"%s\",\"password\":\"%s\"}".formatted(token, password)).status()).isEqualTo(204);
        assertThat(call(HttpMethod.POST, "/users", "iso-b",
                "{\"name\":\"Consultor\",\"email\":\"%s\",\"role\":\"CONSULTANT\"}".formatted(email)).status()).isEqualTo(201);

        Login inA = login(email, password, "iso-a");
        Login inB = login(email, password, "iso-b");

        assertThat(call(HttpMethod.GET, "/tenant/info", null, null, inA.headers()).body()).contains("\"tenantSlug\":\"iso-a\"");
        assertThat(call(HttpMethod.GET, "/units", null, null, inA.headers()).body())
                .contains("\"name\":\"Centro\"").doesNotContain("\"name\":\"Norte\"");
        assertThat(call(HttpMethod.GET, "/tenant/info", null, null, inB.headers()).body()).contains("\"tenantSlug\":\"iso-b\"");
        assertThat(call(HttpMethod.GET, "/units", null, null, inB.headers()).body())
                .contains("\"name\":\"Norte\"").doesNotContain("\"name\":\"Centro\"");
    }

    private long createUnitWithTable(String tenant, String name) {
        long id = idOf(call(HttpMethod.POST, "/units", tenant, unit(name, "Rua XV, 100")), 201);
        idOf(call(HttpMethod.PUT, "/units/" + id + "/price-table", tenant,
                "{\"car\":" + RATES + ",\"motorcycle\":" + RATES + "}"), 200);
        return id;
    }

    private long checkIn(String tenant, long unit, String plate) {
        return idOf(call(HttpMethod.POST, "/units/" + unit + "/stays", tenant, stay(plate)), 201);
    }

    private int staysWithPlate(String tenant, String plate) throws Exception {
        try (Connection db = tenantDatabase(tenant);
             PreparedStatement query = db.prepareStatement("select count(*) from stay where license_plate = ?")) {
            query.setString(1, plate);
            try (ResultSet result = query.executeQuery()) {
                result.next();
                return result.getInt(1);
            }
        }
    }

    private static String unit(String name, String address) {
        return "{\"name\":\"%s\",\"address\":\"%s\",\"city\":\"Joinville\",\"state\":\"SC\",\"capacity\":{\"car\":500,\"motorcycle\":500}}".formatted(name, address);
    }

    private static String stay(String plate) {
        return "{\"licensePlate\":\"%s\",\"brand\":\"Fiat\",\"model\":\"Argo\"}".formatted(plate);
    }

    /** O corpo de erro sem o que muda a cada requisição: o {@code requestId} e o caminho pedido. */
    private static String withoutRequestAndPath(String body) {
        return body.replaceAll("\"(requestId|instance)\":\"[^\"]*\",?", "");
    }

    private static long idOf(Reply reply, int status) {
        assertThat(reply.status()).as(reply.body()).isEqualTo(status);
        return Long.parseLong(firstMatch(reply.body(), "^\\{\"id\":(\\d+),"));
    }

    private static String threadOf(String probe) {
        return probe.substring(0, probe.indexOf('|'));
    }

    private static String firstMatch(String text, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(text);
        assertThat(matcher.find()).as("procurando %s", regex).isTrue();
        return matcher.group(1);
    }
}
