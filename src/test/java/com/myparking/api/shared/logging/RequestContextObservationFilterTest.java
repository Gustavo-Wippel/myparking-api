package com.myparking.api.shared.logging;

import io.micrometer.observation.Observation;
import io.micrometer.observation.tck.TestObservationRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static io.micrometer.observation.tck.TestObservationRegistryAssert.assertThat;

/** O que vai para o span (alta cardinalidade) e o que vai também para a métrica (baixa) (plano 006, T2.2). */
class RequestContextObservationFilterTest {

    private final TestObservationRegistry registry = TestObservationRegistry.create();

    @BeforeEach
    void registerTheFilter() {
        registry.observationConfig().observationFilter(new RequestContextObservationFilter());
    }

    @AfterEach
    void clearTheMdc() {
        MDC.clear();
    }

    @Test
    void anHttpRequestOfATenantCarriesTheTenantAsALabelAndTheIdsOnlyInTheSpan() {
        MDC.put("requestId", "req-1");
        MDC.put("tenant", "acme");
        MDC.put("user", "01a27c8e-4f16-74af-9949-9033e8aaf9e7");

        observeAnHttpRequest();

        assertThat(registry).hasObservationWithNameEqualTo("http.server.requests").that()
                .hasLowCardinalityKeyValue("tenant", "acme")
                .hasHighCardinalityKeyValue("requestId", "req-1")
                .hasHighCardinalityKeyValue("user", "01a27c8e-4f16-74af-9949-9033e8aaf9e7")
                .doesNotHaveLowCardinalityKeyValueWithKey("requestId")
                .doesNotHaveLowCardinalityKeyValueWithKey("user");
    }

    @Test
    void aRouteWithoutTenantOrSessionGetsNoneAndNoUser() {
        MDC.put("requestId", "req-2");

        observeAnHttpRequest();

        assertThat(registry).hasObservationWithNameEqualTo("http.server.requests").that()
                .hasLowCardinalityKeyValue("tenant", "none")
                .hasHighCardinalityKeyValue("requestId", "req-2")
                .doesNotHaveHighCardinalityKeyValueWithKey("user");
    }

    @Test
    void otherObservationsAreLeftAlone() {
        MDC.put("requestId", "req-3");
        MDC.put("tenant", "acme");

        Observation.createNotStarted("jdbc.query", registry).start().stop();

        assertThat(registry).hasObservationWithNameEqualTo("jdbc.query").that()
                .doesNotHaveLowCardinalityKeyValueWithKey("tenant")
                .doesNotHaveHighCardinalityKeyValueWithKey("requestId");
    }

    private void observeAnHttpRequest() {
        var context = new ServerRequestObservationContext(new MockHttpServletRequest("GET", "/units"),
                new MockHttpServletResponse());
        Observation.createNotStarted("http.server.requests", () -> context, registry).start().stop();
    }
}
