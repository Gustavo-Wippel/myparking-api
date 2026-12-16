package com.myparking.api;

import com.myparking.api.shared.logging.RequestIdFilter;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.ObservationView;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import net.ttddyy.observation.tracing.QueryContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.TestInstance;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.core.task.TaskDecorator;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.time.Duration;
import java.time.Instant;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * O contexto da requisição nas outras threads (plano 006, T3.3; RF-05 e D9 da análise 006).
 *
 * <p>Uma sonda registra, no início de cada observação, o requestId do MDC da thread onde ela começou e o
 * caminho até a observação da requisição HTTP (o pai, o avô...). Com a propagação, o envio do e-mail (no
 * {@code applicationTaskExecutor}) e a verificação de integridade do pool novo (no executor do roteador)
 * aparecem na cascata da requisição que os causou.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@Import(ContextPropagationIT.Observations.class)
class ContextPropagationIT extends AbstractIntegrationTest {

    private static final String TENANT = "propagada";

    @Autowired
    Observations observations;

    @Autowired
    TaskDecorator decorator;

    @Autowired
    ObservationRegistry registry;

    @Autowired
    Tracer tracer;

    @BeforeAll
    void aTenant() {
        createTenant("Propagada", TENANT, "26384915000131");
    }

    @Test
    @Order(1) // antes dos outros: é quem faz a primeira requisição com a Empresa
    void theFirstRequestOfATenantShowsThePoolIntegrityCheckInItsCascade() {
        // A primeira requisição com a Empresa cria o pool dela: ainda não existe pool para uma Empresa nova. (O
        // helper cadastra o Gestor antes, e é esse cadastro que chega primeiro ao banco da Empresa.)
        assertThat(call(HttpMethod.GET, "/units", TENANT, null).status()).isEqualTo(200);

        Seen integrity = observations.await(seen -> ("tenant-" + TENANT).equals(seen.dataSource())
                && seen.query() != null && seen.query().contains("from tenant_metadata"));
        assertThat(integrity.underAnHttpRequest()).isTrue();
        assertThat(integrity.requestId()).isNotNull();
    }

    @Test
    void theResetEmailIsSentUnderTheRequestThatAskedForIt() {
        call(HttpMethod.GET, "/units", TENANT, null); // o Gestor da Empresa passa a existir
        observations.clear();

        Reply reply = call(HttpMethod.POST, "/auth/password-reset", null,
                "{\"email\":\"" + managerEmail(TENANT) + "\"}");
        assertThat(reply.status()).isEqualTo(202);

        Seen mail = observations.await(seen -> "myparking.mail.send".equals(seen.name()));
        assertThat(mail.underAnHttpRequest()).isTrue();
        assertThat(mail.thread()).isNotEqualTo(observations.httpThread());
        assertThat(mail.requestId()).isEqualTo(reply.headers().getFirst(RequestIdFilter.HEADER));
    }

    @Test
    void theExecutorThreadIsCleanForTheNextTask() throws Exception {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1); // uma thread só: a segunda tarefa roda na mesma thread da primeira
        executor.setTaskDecorator(decorator);
        executor.initialize();
        try {
            String traceId;
            State first;
            Observation request = Observation.start("teste.propagacao", registry);
            try (Observation.Scope ignored = request.openScope()) {
                MDC.put(RequestIdFilter.MDC_KEY, "pedido-1");
                MDC.put("outra", "fica");
                traceId = tracer.currentSpan().context().traceId();
                first = executor.submit(this::capture).get(5, TimeUnit.SECONDS);
            } finally {
                MDC.clear();
                request.stop();
            }
            State second = executor.submit(this::capture).get(5, TimeUnit.SECONDS);

            assertThat(first.requestId()).isEqualTo("pedido-1");
            assertThat(first.other()).as("só as chaves da requisição seguem").isNull();
            assertThat(first.traceId()).isEqualTo(traceId);
            assertThat(second.thread()).isEqualTo(first.thread());
            assertThat(second.requestId()).isNull();
            assertThat(second.traceId()).isNull();
            assertThat(second.observation()).isFalse();
        } finally {
            executor.shutdown();
        }
    }

    /** O que uma tarefa enxerga na thread do executor. */
    record State(String thread, String requestId, String other, String traceId, boolean observation) {
    }

    private State capture() {
        Span span = tracer.currentSpan();
        return new State(Thread.currentThread().getName(), MDC.get(RequestIdFilter.MDC_KEY), MDC.get("outra"),
                span == null ? null : span.context().traceId(), registry.getCurrentObservation() != null);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Observations implements ObservationHandler<Observation.Context> {

        private final Queue<Seen> seen = new ConcurrentLinkedQueue<>();
        private volatile String httpThread;

        @Override
        public boolean supportsContext(Observation.Context context) {
            return true;
        }

        @Override
        public void onStart(Observation.Context context) {
            if (context instanceof ServerRequestObservationContext) {
                httpThread = Thread.currentThread().getName();
                return;
            }
            QueryContext jdbc = context instanceof QueryContext q ? q : null;
            String query = jdbc != null && !jdbc.getQueries().isEmpty() ? jdbc.getQueries().get(0) : null;
            seen.add(new Seen(context.getName(), jdbc == null ? null : jdbc.getDataSourceName(), query, Thread.currentThread().getName(),
                    MDC.get(RequestIdFilter.MDC_KEY), hasHttpAncestor(context)));
        }

        private static boolean hasHttpAncestor(Observation.ContextView context) {
            ObservationView parent = context.getParentObservation();
            while (parent != null) {
                if (parent.getContextView() instanceof ServerRequestObservationContext) {
                    return true;
                }
                parent = parent.getContextView().getParentObservation();
            }
            return false;
        }

        Seen await(java.util.function.Predicate<Seen> match) {
            Instant until = Instant.now().plus(Duration.ofSeconds(5));
            while (Instant.now().isBefore(until)) {
                for (Seen s : seen) {
                    if (match.test(s)) {
                        return s;
                    }
                }
                Thread.onSpinWait();
            }
            throw new AssertionError("observação não vista; vistas: " + seen);
        }

        String httpThread() {
            return httpThread;
        }

        void clear() {
            seen.clear();
        }
    }

    record Seen(String name, String dataSource, String query, String thread, String requestId, boolean underAnHttpRequest) {
    }
}
