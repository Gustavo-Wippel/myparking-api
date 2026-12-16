package com.myparking.api;

import com.myparking.api.platform.TenantConnectionView;
import com.myparking.api.shared.mail.EmailSender;
import com.myparking.api.tenancy.TenantContext;
import com.myparking.api.tenancy.TenantRegistry;
import com.myparking.api.tenancy.crypto.CredentialCipher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.function.Consumer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Base dos testes de integração (os {@code *IT}, que rodam no {@code ./mvnw verify}), com
 * infraestrutura de verdade:
 *
 * <ul>
 *   <li>dois Postgres 17 descartáveis (Testcontainers), um para o autenticador e um para as
 *       Empresas, inicializados pelos MESMOS scripts da pasta {@code docker/};</li>
 *   <li>a API inteira numa porta aleatória, no perfil {@code test}: segredos fictícios gerados a
 *       cada execução, nada do .env local.</li>
 * </ul>
 *
 * <p><b>Containers e contexto compartilhados (padrão "singleton containers", T1.1 do plano 002).</b>
 * Os containers são {@code static} desta classe: sobem uma vez por execução, e todas as classes
 * filhas usam os mesmos. Como todas também têm a MESMA configuração (as anotações estão aqui, e
 * nenhuma filha acrescenta outra), o Spring reaproveita um único contexto da aplicação entre elas,
 * em vez de subir a API de novo para cada classe. Por isso: <b>uma classe filha não deve acrescentar
 * {@code @Import}, {@code properties} nem {@code @MockitoBean}</b>, senão ganha um contexto próprio.
 * Como o banco também é compartilhado, cada classe usa as próprias Empresas (slugs diferentes).
 *
 * <p><b>Uma thread só no Tomcat</b> ({@code threads.max=1}): toda requisição roda na MESMA thread,
 * reaproveitada. É o pior caso para um {@code ThreadLocal} esquecido (a prova do
 * {@link TenantIsolationIT}) e não atrapalha os outros testes, que fazem uma requisição por vez.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.tomcat.threads.max=1", "server.tomcat.threads.min-spare=1"})
@ActiveProfiles("test")
@Import({AbstractIntegrationTest.TenantContextProbe.class, AbstractIntegrationTest.MailProbe.class})
abstract class AbstractIntegrationTest {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String AUTH_APP_PASSWORD = randomSecret();
    static final String PROVISIONER_PASSWORD = randomSecret();
    private static final String CREDENTIALS_KEY = Base64.getEncoder().encodeToString(randomBytes(32));
    static final String JWT_SECRET = Base64.getEncoder().encodeToString(randomBytes(32));
    /** O primeiro Admin (RN-18), criado pelo AdminBootstrap na subida do contexto de teste. */
    static final String ADMIN_EMAIL = "admin@myparking.test";
    static final String ADMIN_PASSWORD = "Admin-" + randomSecret() + "-9!";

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

    /** O Mailpit (T3.1): recebe os e-mails pelo SMTP (1025) e os mostra pela API HTTP (8025). */
    static final GenericContainer<?> MAILPIT = new GenericContainer<>("axllent/mailpit:v1.35")
            .withExposedPorts(1025, 8025)
            .waitingFor(Wait.forHttp("/api/v1/info").forPort(8025));

    /** O front dos testes: a base de todo link de e-mail. */
    static final String FRONT_URL = "https://app.myparking.test";

    /*
     * Sobem aqui, em paralelo, antes de qualquer coisa: com PER_CLASS, o Spring monta o contexto ao
     * criar a instância do teste, antes do ciclo do @Container. Quem os remove no fim é o Ryuk, um
     * container auxiliar do Testcontainers que apaga tudo quando a JVM do teste termina.
     */
    static {
        Startables.deepStart(AUTH, TENANTS, MAILPIT).join();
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
        registry.add("myparking.jwt.secret", () -> JWT_SECRET);
        registry.add("myparking.admin.email", () -> ADMIN_EMAIL);
        registry.add("myparking.admin.password", () -> ADMIN_PASSWORD);
        registry.add("spring.mail.host", MAILPIT::getHost);
        registry.add("spring.mail.port", () -> MAILPIT.getMappedPort(1025));
        registry.add("spring.mail.properties[mail.smtp.starttls.required]", () -> "false");
        registry.add("myparking.mail.front-url", () -> FRONT_URL);
    }

    /**
     * Uma rota SÓ DOS TESTES, em {@code /platform} (o TenantFilter não roda nela): devolve a thread e
     * o que estiver no TenantContext. Usada pelo {@link TenantIsolationIT}; fica aqui para todas as
     * classes terem a mesma configuração (e o mesmo contexto).
     */
    @RestController
    static class TenantContextProbe {
        @GetMapping("/platform/test/tenant-context")
        String current() {
            return Thread.currentThread().getName() + "|" + TenantContext.current().orElse("nenhuma");
        }
    }

    /**
     * Outra rota só dos testes: envia um e-mail com um link montado pelo {@link EmailSender}, para o
     * {@link MailIT} conferir que o header {@code Host} da requisição não muda o link.
     */
    @RestController
    static class MailProbe {
        private final EmailSender email;

        MailProbe(EmailSender email) {
            this.email = email;
        }

        @PostMapping("/platform/test/mail")
        ResponseEntity<Void> send(@RequestParam String to) {
            email.send(to, "Teste do MyParking", "Abra: " + email.link("/teste", "token-de-teste"));
            return ResponseEntity.noContent().build();
        }
    }

    /**
     * O texto do e-mail mais recente para o endereço, lido pela API HTTP do Mailpit. Espera até 5 segundos.
     * Falha o teste se não chegar nada.
     */
    static String lastMailTo(String address) {
        String base = "http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025);
        RestClient mailpit = RestClient.create(base);
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (System.nanoTime() < deadline) {
            JsonNode found = MAILPIT_JSON.readTree(mailpit.get()
                    .uri(base + "/api/v1/search?query={query}", "to:\"" + address + "\"")
                    .retrieve().body(String.class));
            JsonNode messages = found.path("messages");
            if (!messages.isEmpty()) {
                String id = messages.get(0).path("ID").asString();
                return MAILPIT_JSON.readTree(mailpit.get().uri("/api/v1/message/{id}", id)
                        .retrieve().body(String.class)).path("Text").asString();
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        throw new AssertionError("nenhum e-mail chegou ao Mailpit para " + address);
    }

    /** Quantos e-mails o Mailpit recebeu para o endereço. */
    static int mailCountTo(String address) {
        String base = "http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025);
        return MAILPIT_JSON.readTree(RestClient.create(base).get()
                        .uri(base + "/api/v1/search?query={query}", "to:\"" + address + "\"")
                        .retrieve().body(String.class))
                .path("messages_count").asInt();
    }

    private static final JsonMapper MAILPIT_JSON = JsonMapper.builder().build();

    @Autowired
    private PasswordEncoder passwordEncoder;

    /**
     * Um Admin a mais, gravado direto no autenticador, com a senha dada: para os testes que bloqueiam,
     * trocam ou redefinem a senha sem atrapalhar o Admin principal, que os outros testes usam.
     */
    String insertAdmin(String email, String password) throws SQLException {
        try (Connection auth = authDatabase(); PreparedStatement sql = auth.prepareStatement(
                "insert into app_user (id, email, password_hash, platform_admin, version, created_at, updated_at) "
                        + "values (gen_random_uuid(), ?, ?, true, 0, now(), now()) returning id")) {
            sql.setString(1, email);
            sql.setString(2, passwordEncoder.encode(password));
            try (ResultSet row = sql.executeQuery()) {
                row.next();
                return row.getString(1);
            }
        }
    }

    /** A resposta: status, corpo e headers (Set-Cookie, Location...). */
    record Reply(int status, String body, HttpHeaders headers) {
    }

    @Value("${local.server.port}")
    int port;

    private RestClient client;

    @Autowired
    private TenantRegistry registry;

    @Autowired
    private CredentialCipher cipher;

    /**
     * Uma conexão JDBC direta ao banco da Empresa, com o login da aplicação dela ({@code parking_<slug>_app},
     * ADR 0021), sem a API no caminho: para conferir o que ficou gravado e o que as próprias restrições do
     * banco recusam.
     */
    Connection tenantDatabase(String slug) throws SQLException {
        TenantConnectionView tenant = registry.findConnection(slug).orElseThrow();
        return DriverManager.getConnection(tenant.jdbcUrl(), tenant.dbUsername(),
                cipher.decrypt(tenant.dbPasswordEncrypted(), tenant.slug()));
    }

    /**
     * O banco da Empresa como superusuário do container: só para os testes que simulam uma queda com um
     * gatilho e para ler o catálogo (o login da aplicação não cria funções, gatilhos nem tabelas: menor
     * privilégio, ADR 0004 e ADR 0021).
     */
    Connection tenantDatabaseAsSuperuser(String slug) throws SQLException {
        TenantConnectionView tenant = registry.findConnection(slug).orElseThrow();
        return DriverManager.getConnection(tenant.jdbcUrl(), TENANTS.getUsername(), TENANTS.getPassword());
    }

    /**
     * Uma Sessão aberta pelo login: os dois cookies, já no formato do header {@code Cookie}, e o token CSRF
     * para o header {@code X-XSRF-TOKEN}.
     */
    record Login(String sessionCookie, String csrfToken) {

        /** O header {@code Cookie} com a Sessão e o {@code XSRF-TOKEN}, e o header CSRF. */
        Consumer<HttpHeaders> headers() {
            return headers -> {
                headers.add(HttpHeaders.COOKIE, sessionCookie + "; XSRF-TOKEN=" + csrfToken);
                headers.set("X-XSRF-TOKEN", csrfToken);
            };
        }
    }

    /**
     * Faz login e devolve a Sessão (cookie + token CSRF). Se houver escolha (o Admin, T4.1), entra na
     * "Plataforma". Falha o teste se um dos passos não der 200.
     */
    Login login(String email, String password) {
        return login(email, password, null);
    }

    /**
     * O mesmo, escolhendo a Empresa {@code tenant} se o login pedir a escolha ({@code null}: a "Plataforma").
     * Com uma opção só, a escolha é ignorada: o login já entra.
     */
    Login login(String email, String password, String tenant) {
        Reply reply = call(HttpMethod.POST, "/auth/login", null,
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password));
        assertThat(reply.status()).as("login de %s", email).isEqualTo(200);
        if (reply.body().contains("\"ticket\"")) {
            reply = chooseTenant(ticketOf(reply), tenant);
            assertThat(reply.status()).as("escolha de %s", tenant).isEqualTo(200);
        }
        return loginOf(reply);
    }

    /** O segundo passo do login: o tíquete e a Empresa ({@code null}: a "Plataforma"). */
    Reply chooseTenant(String ticket, String tenant) {
        return call(HttpMethod.POST, "/auth/login/tenant", null, tenant == null
                ? "{\"ticket\":\"%s\"}".formatted(ticket)
                : "{\"ticket\":\"%s\",\"tenant\":\"%s\"}".formatted(ticket, tenant));
    }

    /** O tíquete da resposta do primeiro passo. */
    static String ticketOf(Reply reply) {
        Matcher ticket = Pattern.compile("\"ticket\":\"([A-Za-z0-9_-]+)\"").matcher(reply.body());
        assertThat(ticket.find()).as("a resposta traz o tíquete: %s", reply.body()).isTrue();
        return ticket.group(1);
    }

    /** A Sessão (cookie + token CSRF) de uma resposta que abriu uma. */
    static Login loginOf(Reply reply) {
        List<String> setCookies = reply.headers().get(HttpHeaders.SET_COOKIE);
        return new Login(cookieValue(setCookies, "__Host-session"),
                cookieValue(setCookies, "XSRF-TOKEN").substring("XSRF-TOKEN=".length()));
    }

    /** Só o cookie da Sessão ({@code __Host-session=<jwt>}), para os testes do próprio token. */
    String loginCookie(String email, String password) {
        return login(email, password).sessionCookie();
    }

    /** O header {@code Cookie} com a Sessão, sem o CSRF, para o {@link #call(HttpMethod, String, String, String, Consumer)}. */
    static Consumer<HttpHeaders> withCookie(String cookie) {
        return headers -> headers.add(HttpHeaders.COOKIE, cookie);
    }

    private static String cookieValue(List<String> setCookies, String name) {
        return setCookies.stream().filter(cookie -> cookie.startsWith(name + "="))
                .map(cookie -> cookie.substring(0, cookie.indexOf(';')))
                .findFirst().orElseThrow(() -> new AssertionError("a resposta não trouxe o cookie " + name));
    }

    /**
     * A Sessão de Admin usada pelas chamadas a {@code /platform} (uma por execução: o Argon2 custa a cada
     * login). Se um teste a encerrar, a próxima chamada a {@code /platform} entra de novo.
     */
    private static Login adminSession;

    private synchronized Login adminSession(boolean renew) {
        if (adminSession == null || renew) {
            adminSession = login(ADMIN_EMAIL, ADMIN_PASSWORD);
        }
        return adminSession;
    }

    /** Uma conexão JDBC direta ao autenticador, com o login da API (parking_auth_app). */
    static Connection authDatabase() throws SQLException {
        return DriverManager.getConnection(AUTH.getJdbcUrl(), "parking_auth_app", AUTH_APP_PASSWORD);
    }

    /** Cria uma Empresa pelo fluxo real (banco, login, migrations, senha cifrada) e confere que ficou ACTIVE. */
    void createTenant(String name, String slug, String cnpj) {
        Reply created = call(HttpMethod.POST, "/platform/tenants", null,
                "{\"name\":\"%s\",\"slug\":\"%s\",\"cnpj\":\"%s\"}".formatted(name, slug, cnpj));
        assertThat(created.status()).as("cadastro de %s", slug).isEqualTo(201);
        assertThat(created.body()).contains("\"status\":\"ACTIVE\"");
    }

    /** A senha dos Gestores dos testes (passa pela RN-13). */
    static final String MANAGER_PASSWORD = "Gestor De Teste 2026!";

    /** O e-mail do Gestor que a base cadastra numa Empresa. */
    static String managerEmail(String slug) {
        return "gestor@" + slug + ".test";
    }

    /**
     * As Sessões do Gestor de cada Empresa, usadas pelas chamadas com {@code tenant} (T4.3): a Empresa vem
     * do JWT (T4.2), e o Gestor entra pelo caminho real (cadastro pelo Admin, Convite, senha, login).
     *
     * <p>Uma por Empresa, guardada estática: o Argon2 e o tempo mínimo custam a cada login, e as Empresas
     * de cada classe de teste são só dela (slugs próprios), então nenhuma classe herda a Sessão de outra.
     */
    private static final Map<String, Login> tenantSessions = new HashMap<>();

    private synchronized Login tenantSession(String tenant, boolean renew) {
        Login session = renew ? null : tenantSessions.get(tenant);
        if (session == null) {
            if (!tenantSessions.containsKey(tenant)) {
                inviteManager(tenant);
            }
            session = login(managerEmail(tenant), MANAGER_PASSWORD);
            tenantSessions.put(tenant, session);
        }
        return session;
    }

    /** O Admin cadastra o Gestor, e o Gestor define a senha pelo link do Convite, lido no Mailpit. */
    private void inviteManager(String slug) {
        String email = managerEmail(slug);
        Reply registered = call(HttpMethod.POST, "/platform/tenants/" + tenantIdOf(slug) + "/managers", null,
                "{\"name\":\"Gestor de Teste\",\"email\":\"%s\"}".formatted(email));
        assertThat(registered.status()).as("cadastro do Gestor de %s", slug).isEqualTo(201);
        Matcher link = Pattern.compile("#token=([A-Za-z0-9_-]{43})").matcher(lastMailTo(email));
        assertThat(link.find()).as("o link do Convite de %s", email).isTrue();
        Reply accepted = call(HttpMethod.POST, "/auth/password-reset/confirm", null,
                "{\"token\":\"%s\",\"password\":\"%s\"}".formatted(link.group(1), MANAGER_PASSWORD));
        assertThat(accepted.status()).as("Convite aceito por %s", email).isEqualTo(204);
    }

    /** O id de uma Empresa, pelo slug, lido direto no autenticador. */
    static String tenantIdOf(String slug) {
        try (Connection auth = authDatabase();
             PreparedStatement sql = auth.prepareStatement("select id from tenant where slug = ?")) {
            sql.setString(1, slug);
            try (ResultSet row = sql.executeQuery()) {
                assertThat(row.next()).as("a Empresa %s existe", slug).isTrue();
                return row.getString(1);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Os headers da Sessão "Plataforma" do Admin (cookie e CSRF), para chamar uma rota fora de {@code /platform}. */
    Consumer<HttpHeaders> platformSession() {
        return adminSession(false).headers();
    }

    /**
     * Uma requisição HTTP de verdade à API, com a Sessão que a rota pede:
     * <ul>
     *   <li>{@code /platform}: a Sessão "Plataforma" do Admin;</li>
     *   <li>com {@code tenant}: uma Sessão do Admin naquela Empresa (a Empresa vem do JWT, T4.2);</li>
     *   <li>sem {@code tenant}: nenhuma Sessão.</li>
     * </ul>
     * Sempre com o token CSRF. Se a Sessão tiver sido encerrada por outro teste (401), entra de novo e repete
     * uma vez.
     */
    Reply call(HttpMethod method, String path, String tenant, String json) {
        if (path.startsWith("/platform")) {
            Reply reply = call(method, path, null, json, adminSession(false).headers());
            return reply.status() == 401 ? call(method, path, null, json, adminSession(true).headers()) : reply;
        }
        if (tenant != null) {
            Reply reply = call(method, path, null, json, tenantSession(tenant, false).headers());
            return reply.status() == 401 ? call(method, path, null, json, tenantSession(tenant, true).headers()) : reply;
        }
        return call(method, path, null, json, headers -> {
        });
    }

    /**
     * O mesmo, com os headers dados (Cookie, X-XSRF-TOKEN...). Com {@code tenant}, a Sessão do Admin naquela
     * Empresa vai antes deles.
     */
    Reply call(HttpMethod method, String path, String tenant, String json, Consumer<HttpHeaders> extraHeaders) {
        if (client == null) {
            client = RestClient.builder().baseUrl("http://localhost:" + port).build();
        }
        RestClient.RequestBodySpec request = client.method(method).uri(path).headers(headers -> {
            if (tenant != null) {
                tenantSession(tenant, false).headers().accept(headers);
            }
            extraHeaders.accept(headers);
        });
        if (json != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(json);
        }
        return request.exchange((req, res) -> new Reply(res.getStatusCode().value(),
                new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8), res.getHeaders()));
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
