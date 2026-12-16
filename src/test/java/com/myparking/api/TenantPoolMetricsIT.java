package com.myparking.api;

import com.myparking.api.tenancy.routing.TenantDataSourceFactory;
import com.myparking.api.tenancy.routing.TenantPool;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import java.sql.Connection;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * As métricas dos pools das Empresas (plano 006, T3.2; RF-06 da análise 006).
 *
 * <p>Dois lados da mesma garantia:
 * <ul>
 *   <li>uma requisição da Empresa cria o pool dela pelo roteador, e as métricas aparecem com
 *       {@code pool=tenant-<slug>};</li>
 *   <li>o despejo do cache termina no {@code close()} do Hikari (coberto no {@code TenantRoutingDataSourceTest}), e
 *       o {@code close()} tira as métricas do registro: sem séries "fantasmas" de pools que não existem mais.</li>
 * </ul>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TenantPoolMetricsIT extends AbstractIntegrationTest {

    private static final String TENANT = "medida";
    /** Uma Empresa que o roteador nunca abre: o pool dela só existe dentro do teste de fechamento. */
    private static final String CLOSED = "despejada";

    @Autowired
    MeterRegistry meters;

    @Autowired
    TenantDataSourceFactory tenantPools;

    @BeforeAll
    void aTenant() {
        createTenant("Medida", TENANT, "45162873000139");
        createTenant("Despejada", CLOSED, "58293716000104");
    }

    @Test
    void aTenantRequestPublishesThePoolMetrics() {
        assertThat(call(HttpMethod.GET, "/units", TENANT, null).status()).isEqualTo(200);

        assertThat(meters.find("hikaricp.connections.active").tag("pool", "tenant-" + TENANT).gauge()).isNotNull();
        assertThat(meters.find("hikaricp.connections.max").tag("pool", "tenant-" + TENANT).gauge().value())
                .isEqualTo(5.0);
    }

    @Test
    void closingAPoolRemovesItsMetrics() throws SQLException {
        // O Micrometer identifica um medidor pelo nome e pelas tags: dois pools com o mesmo nome dividiriam os
        // medidores. Por isso, o pool deste teste é de uma Empresa que o roteador não abre.
        TenantPool pool = tenantPools.create(CLOSED);
        try (Connection connection = pool.connections().getConnection()) {
            assertThat(connection.isValid(1)).isTrue();
        }
        assertThat(meters.find("hikaricp.connections.active").tag("pool", "tenant-" + CLOSED).gauge()).isNotNull();

        pool.close(); // o que o despejo do cache faz com o pool (ADR 0022)

        // Todos os medidores do pool (hikaricp.connections, .active, .idle, .pending, .timeout, .usage...).
        assertThat(meters.getMeters()).noneMatch(meter -> meter.getId().getName().startsWith("hikaricp.")
                && ("tenant-" + CLOSED).equals(meter.getId().getTag("pool")));
    }
}
