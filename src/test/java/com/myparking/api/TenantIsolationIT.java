package com.myparking.api;

import com.myparking.api.platform.TenantConnectionView;
import com.myparking.api.tenancy.TenantContext;
import com.myparking.api.tenancy.TenantRegistry;
import com.myparking.api.tenancy.crypto.CredentialCipher;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A prova de isolamento entre Empresas (T6.1, RN-05, RN-08), com infraestrutura de verdade:
 *
 * <ul>
 *   <li>dois Postgres 17 descartáveis (Testcontainers), um para o autenticador e um para as
 *       Empresas, inicializados pelos MESMOS scripts da pasta {@code docker/} (decisão 1a);</li>
 *   <li>a API inteira numa porta aleatória, no perfil {@code test} (decisão 2a): segredos fictícios
 *       gerados a cada execução, nada do .env local;</li>
 *   <li>duas Empresas criadas pelo {@code POST /platform/tenants} real: banco, login, migrations e
 *       senha cifrada, como em produção.</li>
 * </ul>
 *
 * <p><b>Uma thread só no Tomcat</b> ({@code threads.max=1}): toda requisição roda na MESMA thread,
 * reaproveitada. É o pior caso para um {@code ThreadLocal} esquecido, e torna o vazamento
 * determinístico: se o {@code TenantContext} não for limpo, a requisição seguinte o herda.
 *
 * <p>Termina em {@code IT}: roda no {@code ./mvnw verify} (Failsafe), não no {@code ./mvnw test}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.tomcat.threads.max=1", "server.tomcat.threads.min-spare=1"})
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Import(TenantIsolationIT.TenantContextProbe.class)
class TenantIsolationIT {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String AUTH_APP_PASSWORD = randomSecret();
    private static final String PROVISIONER_PASSWORD = randomSecret();
    private static final String PLATFORM_KEY = randomSecret();
    private static final String CREDENTIALS_KEY = Base64.getEncoder().encodeToString(randomBytes(32));

    static final PostgreSQLContainer AUTH = new PostgreSQLContainer("postgres:17")
            .withDatabaseName("autenticador")
            .withUsername("auth_admin")
            .withPassword(randomSecret())
            .withEnv("AUTH_DB_PASSWORD", AUTH_APP_PASSWORD)
            .withCopyFileToContainer(MountableFile.forHostPath("docker/postgres-auth/init/01-create-auth-app-user.sh"),
                    "/docker-entrypoint-initdb.d/01-create-auth-app-user.sh");

    static final PostgreSQLContainer TENANTS = new PostgreSQLContainer("postgres:17")
            .withDatabaseName("postgres")
            .withUsername("tenants_admin")
            .withPassword(randomSecret())
            .withEnv("PROVISIONER_DB_PASSWORD", PROVISIONER_PASSWORD)
            .withCopyFileToContainer(MountableFile.forHostPath("docker/postgres-tenants/init/01-create-provisioner.sh"),
                    "/docker-entrypoint-initdb.d/01-create-provisioner.sh");

    /*
     * Sobem aqui, em paralelo, antes de qualquer coisa: com PER_CLASS, o Spring monta o contexto ao
     * criar a instância do teste, antes do ciclo do @Container. Quem os remove no fim é o Ryuk, um
     * container auxiliar do Testcontainers que apaga tudo quando a JVM do teste termina.
     */
    static {
        Startables.deepStart(AUTH, TENANTS).join();
    }

    /** Liga a API aos containers: roda depois que eles sobem e antes do contexto do Spring. */
    @DynamicPropertySource
    static void connectToContainers(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", AUTH::getJdbcUrl);
        registry.add("spring.datasource.password", () -> AUTH_APP_PASSWORD); // login: parking_auth_app
        registry.add("myparking.provisioning.host", TENANTS::getHost);
        registry.add("myparking.provisioning.port", () -> TENANTS.getMappedPort(5432));
        registry.add("myparking.provisioning.password", () -> PROVISIONER_PASSWORD);
        registry.add("myparking.crypto.tenant-credentials-key", () -> CREDENTIALS_KEY);
        registry.add("myparking.platform.key", () -> PLATFORM_KEY);
    }

    /**
     * Uma rota SÓ DO TESTE, em {@code /platform} (o TenantFilter não roda nela): devolve a thread e o
     * que estiver no TenantContext. Sem a limpeza no {@code finally} do filtro, ela veria a Empresa
     * da requisição anterior.
     */
    @RestController
    static class TenantContextProbe {
        @GetMapping("/platform/test/tenant-context")
        String current() {
            return Thread.currentThread().getName() + "|" + TenantContext.current().orElse("nenhuma");
        }
    }

    private record Reply(int status, String body) {
    }

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private TenantRegistry registry;

    @Autowired
    private CredentialCipher cipher;

    private RestClient client;

    @BeforeAll
    void createTwoTenantsThroughTheRealFlow() {
        client = RestClient.builder().baseUrl("http://localhost:" + port).build();
        for (String[] tenant : new String[][]{{"Isolamento A", "iso-a", "11222333000181"},
                                              {"Isolamento B", "iso-b", "11222333009138"}}) {
            Reply created = call(HttpMethod.POST, "/platform/tenants", null,
                    "{\"name\":\"%s\",\"slug\":\"%s\",\"cnpj\":\"%s\"}".formatted((Object[]) tenant));
            assertThat(created.status()).as("cadastro de %s", tenant[1]).isEqualTo(201);
            assertThat(created.body()).contains("\"status\":\"ACTIVE\"");
        }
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
        Reply withoutTenant = call(HttpMethod.GET, "/tenant/info", null, null);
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

    private Reply call(HttpMethod method, String path, String tenant, String json) {
        RestClient.RequestBodySpec request = client.method(method).uri(path).headers(headers -> {
            if (path.startsWith("/platform")) {
                headers.set("X-Platform-Key", PLATFORM_KEY);
            }
            if (tenant != null) {
                headers.set("X-Tenant-ID", tenant);
            }
        });
        if (json != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(json);
        }
        return request.exchange((req, res) -> new Reply(res.getStatusCode().value(),
                new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8)));
    }

    private static String threadOf(String probe) {
        return probe.substring(0, probe.indexOf('|'));
    }

    private static String firstMatch(String text, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(text);
        assertThat(matcher.find()).as("procurando %s", regex).isTrue();
        return matcher.group(1);
    }

    private static String randomSecret() {
        return HexFormat.of().formatHex(randomBytes(24)); // 48 caracteres, fictício
    }

    private static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }
}
