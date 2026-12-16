package com.myparking.api;

import com.myparking.api.shared.logging.RequestIdFilter;
import io.micrometer.common.KeyValue;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.observation.ServerRequestObservationContext;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * A observação HTTP de uma requisição de verdade recebe o Id da requisição e a Empresa (plano 006, T2.2;
 * ADR 0025). É a trava da ordem dos filtros: o {@code RequestContextObservationFilter} lê o MDC quando a
 * observação termina, e isso só funciona porque o {@link RequestIdFilter} vem antes do filtro de observação do
 * Spring e só limpa o MDC depois dele. Se alguém trocar a ordem, a observação fecha com o MDC já vazio, e o
 * {@code requestId} do span deixa de bater com o header da resposta: estes testes falham.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Import(RequestContextObservationIT.HttpObservations.class)
class RequestContextObservationIT extends AbstractIntegrationTest {

    @Autowired
    HttpObservations observations;

    @BeforeAll
    void createTheTenant() {
        createTenant("Observada", "observada", "81618171000180");
    }

    @Test
    void theSpanOfATenantRequestCarriesTheRequestIdOfTheResponseAndTheTenant() {
        Reply reply = call(HttpMethod.GET, "/vehicle-catalog", "observada", null);

        Map<String, String> keys = observations.of(requestIdOf(reply));
        assertThat(keys).containsEntry("tenant", "observada").containsKey("user");
    }

    @Test
    void aRequestWithoutTenantGetsNone() {
        Reply reply = call(HttpMethod.GET, "/auth/me", null, null, headers -> {
        });

        assertThat(reply.status()).isEqualTo(401);
        Map<String, String> keys = observations.of(requestIdOf(reply));
        assertThat(keys).containsEntry("tenant", "none").doesNotContainKey("user");
    }

    private static String requestIdOf(Reply reply) {
        String requestId = reply.headers().getFirst(RequestIdFilter.HEADER);
        assertThat(requestId).as("o header %s da resposta", RequestIdFilter.HEADER).isNotBlank();
        return requestId;
    }

    /** Guarda as chaves de cada observação HTTP encerrada, como o handler de tracing as vê. */
    @TestConfiguration(proxyBeanMethods = false)
    static class HttpObservations implements ObservationHandler<Observation.Context> {

        private final Queue<Map<String, String>> stopped = new ConcurrentLinkedQueue<>();

        @Override
        public boolean supportsContext(Observation.Context context) {
            // Pelo tipo, e não pelo nome: o Micrometer escolhe os handlers quando cria a observação, e o nome
            // (que vem da convenção) só é definido depois.
            return context instanceof ServerRequestObservationContext;
        }

        @Override
        public void onStop(Observation.Context context) {
            Map<String, String> keys = new HashMap<>();
            for (KeyValue keyValue : context.getAllKeyValues()) {
                keys.put(keyValue.getKey(), keyValue.getValue());
            }
            stopped.add(keys);
        }

        /**
         * As chaves da observação com este Id da requisição. Espera um pouco: o cliente pode ler a resposta antes
         * de o filtro do Spring fechar a observação.
         */
        Map<String, String> of(String requestId) {
            long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
            while (System.nanoTime() < deadline) {
                for (Map<String, String> keys : stopped) {
                    if (requestId.equals(keys.get("requestId"))) {
                        return keys;
                    }
                }
                Thread.onSpinWait();
            }
            return fail("nenhuma observação HTTP com o requestId " + requestId + "; vistas: " + stopped);
        }
    }
}
