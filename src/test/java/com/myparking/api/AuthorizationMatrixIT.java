package com.myparking.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A matriz de permissões (T5.3; RF-11, RN-14), testada a partir dela mesma: o arquivo
 * {@code authorization-matrix.json} diz, para cada rota, quem passa; este teste chama cada rota com cada
 * Perfil e confere o status (o "Authorization Testing Automation" do OWASP).
 *
 * <p>Três garantias:
 * <ol>
 *   <li>cada Perfil recebe o status da matriz em cada rota (o teste parametrizado);</li>
 *   <li>toda rota da API fora de {@code /auth} está na matriz: uma rota nova sem linha aqui quebra o build;</li>
 *   <li>toda rota fora de {@code /auth} tem um {@code @PreAuthorize}, no método ou na classe.</li>
 * </ol>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuthorizationMatrixIT extends AbstractIntegrationTest {

    private static final String MATRIX = "matriz";
    private static final String SPARE = "matriz-reserva";
    private static final String PASSWORD = "Senha Da Matriz 2026!";
    private static final Pattern LINK = Pattern.compile("#token=([A-Za-z0-9_-]{43})");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z]+)}");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final JsonNode MATRIX_FILE = readMatrix();

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    private final Map<String, Consumer<HttpHeaders>> sessions = new HashMap<>();
    private String unit;
    private String stay;

    @BeforeAll
    void createTheTenantsTheSessionsAndTheFixtures() {
        createTenant("Matriz", MATRIX, "35735735000148");
        createTenant("Matriz Reserva", SPARE, "46846846000148");
        unit = numericId(manager(HttpMethod.POST, "/units",
                "{\"name\":\"Unidade da matriz\",\"address\":\"Rua XV, 100\",\"city\":\"Joinville\",\"state\":\"SC\",\"capacity\":{\"car\":500,\"motorcycle\":500}}"));
        assertThat(manager(HttpMethod.PUT, "/units/" + unit + "/price-table", body("PUT /units/{unitId}/price-table"))
                .status()).isEqualTo(200);
        stay = openStay();

        sessions.put("MANAGER", login(managerEmail(MATRIX), MANAGER_PASSWORD).headers());
        String operator = member("OPERATOR");
        String operatorId = uuidOf(manager(HttpMethod.GET, "/users", null), operator);
        assertThat(manager(HttpMethod.PUT, "/users/" + operatorId + "/units", "{\"unitIds\":[" + unit + "]}").status())
                .as("o Operador alcança a Unidade da matriz (RN-15)").isEqualTo(200);
        sessions.put("OPERATOR", login(operator, PASSWORD).headers());
        sessions.put("CONSULTANT", login(member("CONSULTANT"), PASSWORD).headers());
        sessions.put("ADMIN_IN_TENANT", login(ADMIN_EMAIL, ADMIN_PASSWORD, MATRIX).headers());
        sessions.put("PLATFORM_ADMIN", login(ADMIN_EMAIL, ADMIN_PASSWORD).headers());
    }

    /** Cada rota x cada Perfil, na ordem do arquivo (a suspensão vem antes da reativação). */
    Stream<Arguments> cases() {
        List<Arguments> cases = new ArrayList<>();
        for (JsonNode service : MATRIX_FILE.path("services")) {
            for (JsonNode role : MATRIX_FILE.path("roles")) {
                cases.add(Arguments.of(service.path("route").asString(), role.asString()));
            }
        }
        return cases.stream();
    }

    @ParameterizedTest(name = "{0} como {1}")
    @MethodSource("cases")
    void eachRoleGetsWhatTheMatrixSays(String route, String role) {
        JsonNode service = service(route);
        HttpMethod method = HttpMethod.valueOf(route.substring(0, route.indexOf(' ')));
        String path = fill(service.path("path").asString());
        String json = service.has("body") ? fill(service.path("body").toString()) : null;

        // Sempre a Sessão do Perfil, nunca o call(..., tenant, ...): ele usa a do Admin nas rotas /platform.
        Reply reply = call(method, path, null, json, sessions.get(role));

        assertThat(reply.status()).as("%s como %s: %s", route, role, reply.body())
                .isEqualTo(expectedStatus(service, role));
    }

    @Test
    void everyRouteOutsideAuthIsInTheMatrix() {
        Set<String> inTheMatrix = new TreeSet<>();
        MATRIX_FILE.path("services").forEach(service -> inTheMatrix.add(service.path("route").asString()));

        assertThat(guardedRoutes().keySet()).as("rotas da API x linhas da matriz").isEqualTo(inTheMatrix);
    }

    @Test
    void everyRouteOutsideAuthHasAPreAuthorize() {
        guardedRoutes().forEach((route, handler) -> assertThat(
                AnnotatedElementUtils.hasAnnotation(handler.getMethod(), PreAuthorize.class)
                        || AnnotatedElementUtils.hasAnnotation(handler.getBeanType(), PreAuthorize.class))
                .as("%s (%s) sem @PreAuthorize", route, handler).isTrue());
    }

    /**
     * Quem não está em {@code allowed} recebe {@code 403}, menos a Sessão da Plataforma numa rota de
     * Empresa: ela não tem Empresa, e o {@code TenantFilter} responde {@code 400 TENANT_REQUIRED} antes.
     */
    private static int expectedStatus(JsonNode service, String role) {
        boolean allowed = StreamSupport.stream(service.path("allowed").spliterator(), false)
                .anyMatch(allowedRole -> allowedRole.asString().equals(role));
        if (allowed) {
            return service.path("success").asInt();
        }
        boolean tenantRoute = !service.path("path").asString().startsWith("/platform");
        return role.equals("PLATFORM_ADMIN") && tenantRoute ? 400 : 403;
    }

    /** As rotas que o Spring MVC mapeia, fora de {@code /auth} (a entrada), do {@code /error} e das sondas
     * {@code /platform/test/*}, que só existem nos testes (AbstractIntegrationTest).
     */
    private Map<String, HandlerMethod> guardedRoutes() {
        Map<String, HandlerMethod> routes = new HashMap<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> mapping : mappings.getHandlerMethods().entrySet()) {
            RequestMappingInfo info = mapping.getKey();
            for (String pattern : info.getPatternValues()) {
                if (pattern.startsWith("/auth") || pattern.equals("/error") || pattern.startsWith("/platform/test/")) {
                    continue;
                }
                info.getMethodsCondition().getMethods()
                        .forEach(method -> routes.put(method.name() + " " + pattern, mapping.getValue()));
            }
        }
        return routes;
    }

    /** Troca os {placeholders}; os que consomem algo (uma Estadia aberta, um Operador) criam um novo. */
    private String fill(String template) {
        Matcher placeholder = PLACEHOLDER.matcher(template);
        StringBuilder filled = new StringBuilder();
        while (placeholder.find()) {
            String value = switch (placeholder.group(1)) {
                case "uniq" -> HexFormat.of().formatHex(randomBytes(4));
                case "unit" -> unit;
                case "stay" -> stay;
                case "openStay" -> openStay();
                case "plate" -> randomPlate();
                case "newOperator" -> uuidId(manager(HttpMethod.POST, "/users", fill(body("POST /users"))));
                case "tenantId" -> tenantIdOf(MATRIX);
                case "spareTenantId" -> tenantIdOf(SPARE);
                case "slug" -> "matriz-" + HexFormat.of().formatHex(randomBytes(4));
                case "cnpj" -> randomCnpj();
                default -> placeholder.group(); // um {id} no JSON, por exemplo: fica como está
            };
            placeholder.appendReplacement(filled, Matcher.quoteReplacement(value));
        }
        return placeholder.appendTail(filled).toString();
    }

    private String openStay() {
        return numericId(manager(HttpMethod.POST, "/units/" + unit + "/stays", fill(body("POST /units/{unitId}/stays"))));
    }

    /** Um Usuário com o Convite aceito, cadastrado pelo Gestor. */
    private String member(String role) {
        String email = role.toLowerCase() + "-" + HexFormat.of().formatHex(randomBytes(4)) + "@matriz.test";
        assertThat(manager(HttpMethod.POST, "/users",
                "{\"name\":\"Membro\",\"email\":\"%s\",\"role\":\"%s\"}".formatted(email, role)).status())
                .isEqualTo(201);
        Matcher link = LINK.matcher(lastMailTo(email));
        assertThat(link.find()).isTrue();
        assertThat(call(HttpMethod.POST, "/auth/password-reset/confirm", null,
                "{\"token\":\"%s\",\"password\":\"%s\"}".formatted(link.group(1), PASSWORD)).status())
                .isEqualTo(204);
        return email;
    }

    private Reply manager(HttpMethod method, String path, String json) {
        return call(method, path, MATRIX, json);
    }

    private static String body(String route) {
        return service(route).path("body").toString();
    }

    private static JsonNode service(String route) {
        for (JsonNode service : MATRIX_FILE.path("services")) {
            if (service.path("route").asString().equals(route)) {
                return service;
            }
        }
        throw new AssertionError("a matriz não tem a rota " + route);
    }

    private static String numericId(Reply created) {
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        return created.body().replaceAll("^\\{\"id\":(\\d+),.*", "$1");
    }

    /** O id do Usuário com este e-mail, na lista da equipe. */
    private static String uuidOf(Reply team, String email) {
        Matcher id = Pattern.compile("\"id\":\"([^\"]+)\",\"name\":\"[^\"]*\",\"email\":\"" + Pattern.quote(email) + "\"")
                .matcher(team.body());
        assertThat(id.find()).as("%s na lista: %s", email, team.body()).isTrue();
        return id.group(1);
    }

    private static String uuidId(Reply created) {
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        return created.body().replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
    }

    /** Uma placa no formato antigo (ABC1234), que o check-in aceita. */
    private static String randomPlate() {
        StringBuilder plate = new StringBuilder();
        for (int i = 0; i < 3; i++) {
            plate.append((char) ('A' + RANDOM.nextInt(26)));
        }
        return plate.append(1000 + RANDOM.nextInt(9000)).toString();
    }

    /** Um CNPJ válido ao acaso: 12 dígitos e os dois verificadores (módulo 11). */
    private static String randomCnpj() {
        StringBuilder cnpj = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            cnpj.append(RANDOM.nextInt(10));
        }
        cnpj.append("0001");
        cnpj.append(checkDigit(cnpj, new int[]{5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2}));
        cnpj.append(checkDigit(cnpj, new int[]{6, 5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2}));
        return cnpj.toString();
    }

    private static int checkDigit(CharSequence digits, int[] weights) {
        int sum = 0;
        for (int i = 0; i < weights.length; i++) {
            sum += (digits.charAt(i) - '0') * weights[i];
        }
        int rest = sum % 11;
        return rest < 2 ? 0 : 11 - rest;
    }

    private static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private static JsonNode readMatrix() {
        try (InputStream file = AuthorizationMatrixIT.class.getResourceAsStream("/authorization-matrix.json")) {
            return JsonMapper.builder().build().readTree(file);
        } catch (IOException e) {
            throw new IllegalStateException("authorization-matrix.json", e);
        }
    }
}
