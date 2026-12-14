package com.myparking.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** {@code GET /vehicle-catalog} na API de verdade (plano 002, T1.2; RF-10, P3). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VehicleCatalogIT extends AbstractIntegrationTest {

    @BeforeAll
    void createTenant() {
        createTenant("Catálogo A", "cat-a", "11444777000161");
    }

    @Test
    void anActiveTenantReadsTheCatalog() {
        Reply reply = call(HttpMethod.GET, "/vehicle-catalog", "cat-a", null);

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body())
                .contains("{\"name\":\"Fiat\",\"models\":[{\"name\":\"Argo\",\"type\":\"CAR\"}")
                .contains("{\"name\":\"CG 160\",\"type\":\"MOTORCYCLE\"}")
                .contains("{\"name\":\"Outra\",\"models\":[{\"name\":\"Outro (carro)\",\"type\":\"CAR\"},"
                        + "{\"name\":\"Outro (moto)\",\"type\":\"MOTORCYCLE\"}]}");
    }

    @Test
    void likeEveryRouteOutsidePlatformItRequiresATenant() {
        // A Sessão "Plataforma" do Admin é válida, mas não tem Empresa (T4.2).
        Reply reply = call(HttpMethod.GET, "/vehicle-catalog", null, null, platformSession());

        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.body()).contains("\"code\":\"TENANT_REQUIRED\"");
    }

    @Test
    void withoutASessionItIs401() {
        Reply reply = call(HttpMethod.GET, "/vehicle-catalog", null, null);

        assertThat(reply.status()).isEqualTo(401);
        assertThat(reply.body()).contains("\"code\":\"UNAUTHENTICATED\"");
    }
}
