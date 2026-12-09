package com.myparking.api.tenancy;

import com.myparking.api.shared.error.ApiException;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * O filtro isolado, com requisições simuladas e o resolver do header (o do perfil dev). Todas as
 * requisições de um teste rodam na MESMA thread, como acontece com as threads reaproveitadas do
 * Tomcat: é isso que permite testar o vazamento.
 */
class TenantFilterTest {

    private final List<ApiException> resolved = new ArrayList<>();
    private final HandlerExceptionResolver recordingResolver = (request, response, handler, ex) -> {
        resolved.add((ApiException) ex);
        return new ModelAndView();
    };
    private final TenantFilter filter = new TenantFilter(new HeaderTenantResolver(), recordingResolver);

    @AfterEach
    void cleanUp() {
        MDC.clear(); // no app, quem faz isto é o RequestIdFilter
    }

    @Test
    void setsTheTenantForTheRestOfTheChainAndClearsTheContextAfterwards() throws Exception {
        AtomicReference<Optional<String>> seenByController = new AtomicReference<>();
        AtomicReference<String> seenByLogs = new AtomicReference<>();
        FilterChain chain = (request, response) -> {
            seenByController.set(TenantContext.current());
            seenByLogs.set(MDC.get(TenantFilter.MDC_KEY));
        };

        filter.doFilter(request("/parking/checkin", "demo-a"), new MockHttpServletResponse(), chain);

        assertThat(seenByController.get()).contains("demo-a");
        assertThat(seenByLogs.get()).isEqualTo("demo-a");
        assertThat(TenantContext.current()).as("contexto limpo no finally").isEmpty();
        assertThat(MDC.get(TenantFilter.MDC_KEY)).as("MDC fica para o RequestIdFilter").isEqualTo("demo-a");
    }

    @Test
    void clearsTheContextEvenWhenTheRequestFails() {
        FilterChain failingChain = (request, response) -> {
            throw new IllegalStateException("falha no controller");
        };

        assertThatThrownBy(() -> filter.doFilter(request("/parking/checkin", "demo-a"),
                new MockHttpServletResponse(), failingChain))
                .isInstanceOf(IllegalStateException.class);

        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    void theNextRequestOnTheSameThreadDoesNotInheritTheTenant() throws Exception {
        filter.doFilter(request("/parking/checkin", "demo-a"), new MockHttpServletResponse(), new MockFilterChain());

        // Mesma thread, rota sem Empresa: o filtro nem roda, e o contexto precisa estar vazio.
        AtomicReference<Optional<String>> seen = new AtomicReference<>();
        filter.doFilter(request("/platform/tenants", null), new MockHttpServletResponse(),
                (request, response) -> seen.set(TenantContext.current()));

        assertThat(seen.get()).as("nada herdado da requisição anterior").isEmpty();
    }

    @Test
    void withoutATenantRespondsTenantRequired() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request("/parking/checkin", null), new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).as("a cadeia parou").isNull();
        assertThat(resolved).singleElement().satisfies(ex -> {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(ex.getCode()).isEqualTo("TENANT_REQUIRED");
        });
    }

    @Test
    void anInvalidValueGetsTheGenericForbiddenAndNeverReachesTheLogs() throws Exception {
        for (String invalid : new String[]{"Demo-A", "../x", "demo_a", "a\nINFO forjado", "x".repeat(200)}) {
            resolved.clear();
            MockFilterChain chain = new MockFilterChain();

            filter.doFilter(request("/parking/checkin", invalid), new MockHttpServletResponse(), chain);

            assertThat(chain.getRequest()).as("a cadeia parou para %s", invalid).isNull();
            assertThat(resolved).singleElement().satisfies(ex -> {
                assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
                assertThat(ex.getBody().getDetail()).isEqualTo("Acesso negado.");
            });
            assertThat(MDC.get(TenantFilter.MDC_KEY)).isNull();
            assertThat(TenantContext.current()).isEmpty();
        }
    }

    @Test
    void platformAndActuatorRoutesHaveNoTenant() throws Exception {
        for (String path : new String[]{"/platform", "/platform/tenants", "/actuator/health"}) {
            MockFilterChain chain = new MockFilterChain();

            filter.doFilter(request(path, null), new MockHttpServletResponse(), chain);

            assertThat(chain.getRequest()).as("%s seguiu sem Empresa", path).isNotNull();
        }
        assertThat(resolved).isEmpty();
    }

    @Test
    void aLookAlikePathIsNotExempt() throws Exception {
        // "/platformx" não está abaixo de "/platform".
        filter.doFilter(request("/platformx", null), new MockHttpServletResponse(), new MockFilterChain());

        assertThat(resolved).singleElement().satisfies(ex -> assertThat(ex.getCode()).isEqualTo("TENANT_REQUIRED"));
    }

    @Test
    void outsideTheDevProfileNoRequestHasATenant() throws Exception {
        TenantFilter closed = new TenantFilter(new NoTenantResolver(), recordingResolver);

        closed.doFilter(request("/parking/checkin", "demo-a"), new MockHttpServletResponse(), new MockFilterChain());

        assertThat(resolved).singleElement().satisfies(ex -> assertThat(ex.getCode()).isEqualTo("TENANT_REQUIRED"));
    }

    private static MockHttpServletRequest request(String servletPath, String tenantHeader) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", servletPath);
        request.setServletPath(servletPath);
        if (tenantHeader != null) {
            request.addHeader(HeaderTenantResolver.HEADER, tenantHeader);
        }
        return request;
    }
}
