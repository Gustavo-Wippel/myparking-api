package com.myparking.api;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A plataforma pela Sessão do Admin, com CSRF, e o registro de quem mudou o status (T2.3; RF-13, RN-14;
 * ADRs 0012 e 0015).
 */
class PlatformSessionIT extends AbstractIntegrationTest {

    private static final String SUSPEND = "{\"reason\":\"Teste de quem fez\"}";

    @Test
    void theLoginAlsoHandsOverTheCsrfCookieReadableByTheFront() {
        Reply reply = call(HttpMethod.POST, "/auth/login", null,
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(ADMIN_EMAIL, ADMIN_PASSWORD));

        List<String> cookies = reply.headers().get(HttpHeaders.SET_COOKIE);
        assertThat(cookies).anySatisfy(cookie -> assertThat(cookie).startsWith("XSRF-TOKEN=")
                .contains("Path=/").contains("Secure").contains("SameSite=Strict").doesNotContain("HttpOnly"));
    }

    @Test
    void withoutASessionThePlatformAnswers401() {
        Reply reply = call(HttpMethod.GET, "/platform/tenants", null, null, headers -> {
        });

        assertThat(reply.status()).isEqualTo(401);
        assertThat(reply.body()).contains("UNAUTHENTICATED");
    }

    @Test
    void aChangeWithoutTheCsrfHeaderIsRefusedAndAReadDoesNotNeedIt() {
        Login admin = login(ADMIN_EMAIL, ADMIN_PASSWORD);
        String json = "{\"name\":\"Sem CSRF\",\"slug\":\"sem-csrf\",\"cnpj\":\"11222333000181\"}";

        Reply withoutHeader = call(HttpMethod.POST, "/platform/tenants", null, json,
                withCookie(admin.sessionCookie() + "; XSRF-TOKEN=" + admin.csrfToken()));
        Reply wrongHeader = call(HttpMethod.POST, "/platform/tenants", null, json, headers -> {
            headers.add(HttpHeaders.COOKIE, admin.sessionCookie() + "; XSRF-TOKEN=" + admin.csrfToken());
            headers.set("X-XSRF-TOKEN", "outro-valor");
        });
        Reply read = call(HttpMethod.GET, "/platform/tenants", null, null, withCookie(admin.sessionCookie()));

        assertThat(withoutHeader.status()).isEqualTo(403);
        assertThat(withoutHeader.body()).contains("\"code\":\"ACCESS_DENIED\"");
        assertThat(wrongHeader.status()).isEqualTo(403);
        assertThat(read.status()).isEqualTo(200);
    }

    @Test
    void theLogoutAlsoNeedsTheCsrfHeader() {
        Login admin = login(ADMIN_EMAIL, ADMIN_PASSWORD);

        Reply withoutHeader = call(HttpMethod.POST, "/auth/logout", null, null, withCookie(admin.sessionCookie()));
        Reply withHeader = call(HttpMethod.POST, "/auth/logout", null, null, admin.headers());

        assertThat(withoutHeader.status()).isEqualTo(403);
        assertThat(withHeader.status()).isEqualTo(204);
    }

    @Test
    void aSessionThatIsNotOfTheAdminCannotUseThePlatform() throws Exception {
        // Uma Sessão de verdade, com o Perfil trocado num token assinado com a chave certa: simula um
        // Gestor (que só existe a partir da Fase 3) e testa só a autorização.
        Login admin = login(ADMIN_EMAIL, ADMIN_PASSWORD);
        String token = admin.sessionCookie().substring(admin.sessionCookie().indexOf('=') + 1);
        JWTClaimsSet manager = new JWTClaimsSet.Builder(SignedJWT.parse(token).getJWTClaimsSet())
                .claim("role", "MANAGER").build();
        SignedJWT signed = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), manager);
        signed.sign(new MACSigner(Base64.getDecoder().decode(JWT_SECRET)));
        Login asManager = new Login("__Host-session=" + signed.serialize(), admin.csrfToken());

        Reply read = call(HttpMethod.GET, "/platform/tenants", null, null, asManager.headers());

        assertThat(read.status()).isEqualTo(403);
        assertThat(read.body()).contains("ACCESS_DENIED");
    }

    @Test
    void aStatusChangeRecordsTheAdminWhoAskedAndTheSystemStepsRecordNobody() {
        createTenant("Quem Fez", "quem-fez", "11222333000262");
        String id = call(HttpMethod.GET, "/platform/tenants?size=100", null, null).body()
                .replaceAll(".*\"id\":\"([^\"]+)\",\"slug\":\"quem-fez\".*", "$1");
        String adminId = call(HttpMethod.GET, "/auth/me", null, null,
                withCookie(loginCookie(ADMIN_EMAIL, ADMIN_PASSWORD))).body()
                .replaceAll(".*\"userId\":\"([^\"]+)\".*", "$1");

        assertThat(call(HttpMethod.POST, "/platform/tenants/" + id + "/suspend", null, SUSPEND).status())
                .isEqualTo(200);
        String history = call(HttpMethod.GET, "/platform/tenants/" + id, null, null).body();

        assertThat(UUID.fromString(adminId)).isNotNull();
        assertThat(history)
                .contains("\"from\":null,\"to\":\"PROVISIONING\",\"reason\":null")
                .contains("\"to\":\"SUSPENDED\",\"reason\":\"Teste de quem fez\"");
        assertThat(history.split("\\{\"from\"")).filteredOn(change -> change.contains("\"to\":\"SUSPENDED\""))
                .singleElement().asString().contains("\"changedBy\":\"" + adminId + "\"");
        assertThat(history.split("\\{\"from\"")).filteredOn(change -> change.contains("\"to\":\"PROVISIONING\""))
                .singleElement().asString().contains("\"changedBy\":\"" + adminId + "\"");
        assertThat(history.split("\\{\"from\"")).filteredOn(change -> change.contains("\"to\":\"ACTIVE\""))
                .singleElement().asString().contains("\"changedBy\":null");
    }
}
