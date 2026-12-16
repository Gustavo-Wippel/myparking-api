package com.myparking.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpMethod;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A Empresa vem do JWT (T4.2; isolamento, ADR 0011): o {@code TenantFilter}, dentro da cadeia do Spring
 * Security, a lê da Sessão, e nenhum header a escolhe.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TenantFromTokenIT extends AbstractIntegrationTest {

    private static final String A = "token-a";
    private static final String B = "token-b";
    private static final String SUSPENDED_LATER = "token-suspensa";

    @BeforeAll
    void createTheTenants() {
        createTenant("Token A", A, "56756756000110");
        createTenant("Token B", B, "67867867000110");
        createTenant("Token Suspensa", SUSPENDED_LATER, "78978978000110");
    }

    @Test
    void theTenantFilterFindsTheTenantOfTheToken() {
        Reply reply = call(HttpMethod.GET, "/tenant/info", A, null);

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body()).contains("\"tenantSlug\":\"" + A + "\"");
    }

    @Test
    void theOldHeaderSentOnPurposeIsIgnored() {
        Reply reply = call(HttpMethod.GET, "/tenant/info", A, null, headers -> headers.set("X-Tenant-ID", B));

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body()).as("a Empresa da Sessão, não a do header").contains("\"tenantSlug\":\"" + A + "\"");
    }

    @Test
    void withoutASessionATenantRouteIs401EvenWithTheHeader() {
        Reply reply = call(HttpMethod.GET, "/tenant/info", null, null, headers -> headers.set("X-Tenant-ID", A));

        assertThat(reply.status()).isEqualTo(401);
        assertThat(reply.body()).contains("\"code\":\"UNAUTHENTICATED\"");
    }

    @Test
    void aPlatformSessionOnATenantRouteIsStillTenantRequired() {
        Reply reply = call(HttpMethod.GET, "/units", null, null, platformSession());

        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.body()).contains("\"code\":\"TENANT_REQUIRED\"");
    }

    @Test
    void anUnknownRouteWithoutASessionIs401NotAHintThatItExists() {
        assertThat(call(HttpMethod.GET, "/nao-existe", null, null).status()).isEqualTo(401);
    }

    @Test
    void aSuspensionCountsOnTheNextRequestOfAnOpenSession() throws SQLException {
        assertThat(call(HttpMethod.GET, "/tenant/info", SUSPENDED_LATER, null).status()).isEqualTo(200);
        assertThat(call(HttpMethod.POST, "/platform/tenants/" + tenantId(SUSPENDED_LATER) + "/suspend", null,
                "{\"reason\":\"Teste da Empresa do token\"}").status()).isEqualTo(200);

        Reply reply = call(HttpMethod.GET, "/tenant/info", SUSPENDED_LATER, null);

        assertThat(reply.status()).isEqualTo(403);
        assertThat(reply.body()).contains("\"code\":\"TENANT_SUSPENDED\"");
    }

    private static String tenantId(String slug) throws SQLException {
        try (Connection auth = authDatabase();
             PreparedStatement sql = auth.prepareStatement("select id from tenant where slug = ?")) {
            sql.setString(1, slug);
            try (ResultSet row = sql.executeQuery()) {
                assertThat(row.next()).isTrue();
                return row.getString(1);
            }
        }
    }
}
