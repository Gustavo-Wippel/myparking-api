package com.myparking.api.tenancy;

import com.myparking.api.shared.error.ApiException;
import jakarta.servlet.FilterChain;
import com.myparking.api.platform.TenantStatus;
import com.myparking.api.platform.TenantStatusView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * O filtro isolado, com requisições simuladas e o resolver do header (o do perfil dev). Todas as
 * requisições de um teste rodam na MESMA thread, como acontece com as threads reaproveitadas do
 * Tomcat: é isso que permite testar o vazamento.
 */
class TenantFilterTest {

    private final List<Exception> resolved = new ArrayList<>();
    private final HandlerExceptionResolver recordingResolver = (request, response, handler, ex) -> {
        resolved.add(ex);
        return new ModelAndView();
    };
    private final TenantRegistry registry = mock(TenantRegistry.class); // slug desconhecido: Optional.empty()
    private final TenantAvailability availability = new TenantAvailability();
    private final TenantFilter filter = new TenantFilter(new HeaderTenantResolver(), registry, availability, recordingResolver);

    @BeforeEach
    void registerTenants() {
        when(registry.find("demo-a")).thenReturn(Optional.of(view("demo-a", TenantStatus.ACTIVE)));
        when(registry.find("demo-b")).thenReturn(Optional.of(view("demo-b", TenantStatus.ACTIVE)));
        when(registry.find("suspensa")).thenReturn(Optional.of(view("suspensa", TenantStatus.SUSPENDED)));
        when(registry.find("provisionando")).thenReturn(Optional.of(view("provisionando", TenantStatus.PROVISIONING)));
        when(registry.find("falhou")).thenReturn(Optional.of(view("falhou", TenantStatus.FAILED)));
    }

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
        assertThat(resolved).singleElement().isInstanceOfSatisfying(ApiException.class, ex -> {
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
            assertThat(resolved).singleElement().isInstanceOfSatisfying(ApiException.class, ex -> {
                assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
                assertThat(ex.getBody().getDetail()).isEqualTo("Acesso negado.");
            });
            assertThat(MDC.get(TenantFilter.MDC_KEY)).isNull();
            assertThat(TenantContext.current()).isEmpty();
        }
    }

    @Test
    void platformRoutesHaveNoTenant() throws Exception {
        for (String path : new String[]{"/platform", "/platform/tenants", "/platform/tenants/1/suspend"}) {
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

        assertThat(resolved).singleElement().isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.getCode()).isEqualTo("TENANT_REQUIRED"));
    }

    @Test
    void outsideTheDevProfileNoRequestHasATenant() throws Exception {
        TenantFilter closed = new TenantFilter(new NoTenantResolver(), registry, availability, recordingResolver);

        closed.doFilter(request("/parking/checkin", "demo-a"), new MockHttpServletResponse(), new MockFilterChain());

        assertThat(resolved).singleElement().isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.getCode()).isEqualTo("TENANT_REQUIRED"));
    }

    private static MockHttpServletRequest request(String servletPath, String tenantHeader) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", servletPath);
        request.setServletPath(servletPath);
        if (tenantHeader != null) {
            request.addHeader(HeaderTenantResolver.HEADER, tenantHeader);
        }
        return request;
    }

    @Test
    void anUnknownTenantGetsTheSameGenericForbiddenAsAnInvalidValue() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request("/parking/checkin", "nao-existe"), new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isNull();
        assertThat(resolved).singleElement().isInstanceOfSatisfying(ApiException.class, ex -> {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(ex.getCode()).isEqualTo("FORBIDDEN");
            assertThat(ex.getBody().getDetail()).isEqualTo("Acesso negado.");
        });
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    void anInvalidValueDoesNotEvenReachTheDatabase() throws Exception {
        filter.doFilter(request("/parking/checkin", "../x"), new MockHttpServletResponse(), new MockFilterChain());

        verify(registry, never()).find(org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void aSuspendedTenantGetsTenantSuspended() throws Exception {
        assertRefused("suspensa", HttpStatus.FORBIDDEN, "TENANT_SUSPENDED");
    }

    @Test
    void aTenantThatIsNotReadyYetGetsTenantUnavailable() throws Exception {
        assertRefused("provisionando", HttpStatus.SERVICE_UNAVAILABLE, "TENANT_UNAVAILABLE");
        resolved.clear();
        assertRefused("falhou", HttpStatus.SERVICE_UNAVAILABLE, "TENANT_UNAVAILABLE");
    }

    @Test
    void anActiveTenantMarkedUnavailableInMemoryGetsTenantUnavailable() throws Exception {
        availability.markUnavailable("demo-a"); // ex.: falhou na verificação de integridade

        assertRefused("demo-a", HttpStatus.SERVICE_UNAVAILABLE, "TENANT_UNAVAILABLE");
        resolved.clear();
        MockFilterChain other = new MockFilterChain();
        filter.doFilter(request("/parking/checkin", "demo-b"), new MockHttpServletResponse(), other);
        assertThat(other.getRequest()).as("as outras Empresas seguem normais").isNotNull();
    }

    @Test
    void aFailingLookupGoesToTheStandardErrorHandling() throws Exception {
        RuntimeException databaseDown = new IllegalStateException("autenticador fora do ar");
        when(registry.find("demo-a")).thenThrow(databaseDown);
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request("/parking/checkin", "demo-a"), new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isNull();
        assertThat(resolved).containsExactly(databaseDown); // vira 500 INTERNAL_ERROR no handler global
        assertThat(TenantContext.current()).isEmpty();
    }

    private void assertRefused(String slug, HttpStatus status, String code) throws Exception {
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request("/parking/checkin", slug), new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).as("a cadeia parou para %s", slug).isNull();
        assertThat(resolved).singleElement().isInstanceOfSatisfying(ApiException.class, ex -> {
            assertThat(ex.getStatusCode()).isEqualTo(status);
            assertThat(ex.getCode()).isEqualTo(code);
        });
        assertThat(TenantContext.current()).isEmpty();
        assertThat(MDC.get(TenantFilter.MDC_KEY)).as("a recusa sai no log com a Empresa").isEqualTo(slug);
    }

    private static TenantStatusView view(String slug, TenantStatus status) {
        return new TenantStatusView(UUID.randomUUID(), slug, status);
    }
}
