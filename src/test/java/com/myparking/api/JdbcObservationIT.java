package com.myparking.api;

import com.myparking.api.tenancy.routing.TenantRoutingDataSource;
import io.micrometer.common.KeyValue;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import net.ttddyy.observation.tracing.QueryContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;

import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * O proxy JDBC em cada pool (plano 006, T3.1; ADR 0026).
 *
 * <p>Uma sonda guarda as observações de consulta ({@code jdbc.query}) com as chaves que viram atributos do span.
 * O Check-in passa pela API de verdade: o Hibernate faz o {@code INSERT} da Estadia pelo roteador, e a consulta
 * tem de aparecer em nome do pool da Empresa, com o texto e sem a placa.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Import(JdbcObservationIT.QueryObservations.class)
class JdbcObservationIT extends AbstractIntegrationTest {

    private static final String TENANT = "consultada";
    private static final String PLATE = "OBS4E56";

    @Autowired
    QueryObservations queries;

    @Autowired
    ApplicationContext context;

    private long unit;

    @BeforeAll
    void aUnitWithPrices() {
        createTenant("Consultada", TENANT, "73615824000140");
        unit = idOf(call(HttpMethod.POST, "/units", TENANT,
                "{\"name\":\"Centro\",\"address\":\"Rua XV, 100\",\"city\":\"Joinville\",\"state\":\"SC\","
                        + "\"capacity\":{\"car\":10,\"motorcycle\":10}}"), 201);
        String rates = "{\"toleranceMinutes\":15,\"firstHourPrice\":10.00,\"fractionMinutes\":15,"
                + "\"fractionPrice\":3.00,\"dailyCap\":50.00}";
        idOf(call(HttpMethod.PUT, "/units/" + unit + "/price-table", TENANT,
                "{\"car\":" + rates + ",\"motorcycle\":" + rates + "}"), 200);
    }

    @Test
    void theStayInsertIsTracedUnderTheTenantPoolWithoutThePlate() {
        queries.clear();

        idOf(call(HttpMethod.POST, "/units/" + unit + "/stays", TENANT,
                "{\"licensePlate\":\"" + PLATE + "\",\"brand\":\"Fiat\",\"model\":\"Argo\"}"), 201);

        List<KeyValue> insert = queries.seen().stream()
                .filter(keys -> keys.stream().anyMatch(k -> k.getKey().startsWith("jdbc.query[")
                        && k.getValue().toLowerCase().startsWith("insert into stay")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("nenhum INSERT de Estadia observado: " + queries.seen()));

        assertThat(insert).contains(KeyValue.of("jdbc.datasource.name", "tenant-" + TENANT));
        assertThat(insert).filteredOn(k -> k.getKey().startsWith("jdbc.query["))
                .allSatisfy(k -> assertThat(k.getValue()).contains("?"));
        assertThat(insert).noneMatch(k -> k.getKey().startsWith("jdbc.params["));
        assertThat(insert).noneMatch(k -> k.getValue().contains(PLATE));
    }

    @Test
    void theAuthenticatorQueriesAreTracedUnderTheirOwnName() {
        queries.clear();

        assertThat(call(HttpMethod.GET, "/units", TENANT, null).status()).isEqualTo(200);

        assertThat(queries.seen()).anyMatch(keys -> keys.contains(KeyValue.of("jdbc.datasource.name", "auth")));
    }

    @Test
    void theRouterIsNotWrapped() {
        assertThat(context.getBean("tenantDataSource")).isExactlyInstanceOf(TenantRoutingDataSource.class);
    }

    private static long idOf(Reply reply, int status) {
        assertThat(reply.status()).as(reply.body()).isEqualTo(status);
        Matcher id = Pattern.compile("^\\{\"id\":(\\d+),").matcher(reply.body());
        assertThat(id.find()).as(reply.body()).isTrue();
        return Long.parseLong(id.group(1));
    }

    /** Guarda as chaves de cada observação de consulta no fim dela, quando a convenção já as preencheu. */
    @TestConfiguration(proxyBeanMethods = false)
    static class QueryObservations implements ObservationHandler<QueryContext> {

        private final Queue<List<KeyValue>> seen = new ConcurrentLinkedQueue<>();

        @Override
        public boolean supportsContext(Observation.Context context) {
            return context instanceof QueryContext;
        }

        @Override
        public void onStop(QueryContext context) {
            seen.add(List.copyOf(context.getAllKeyValues().stream().toList()));
        }

        List<List<KeyValue>> seen() {
            return List.copyOf(seen);
        }

        void clear() {
            seen.clear();
        }
    }
}
