package com.myparking.api.tenancy;

import com.myparking.api.tenancy.routing.TenantDataSourceFactory;
import com.myparking.api.tenancy.routing.TenantRoutingDataSource;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * O roteador isolado, com a fábrica de pools simulada (nenhum banco de verdade). Fica no pacote
 * {@code tenancy} porque só ele pode definir o {@link TenantContext}, como o TenantFilter faz.
 */
class TenantRoutingDataSourceTest {

    private final TenantDataSourceFactory factory = mock(TenantDataSourceFactory.class);
    private final TenantRoutingDataSource router = new TenantRoutingDataSource(factory);

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
    }

    @Test
    void withoutATenantThereIsNoFallbackDatabase() {
        assertThatThrownBy(router::getConnection)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("sem fallback");
        verify(factory, never()).create(anyString());
    }

    @Test
    void routesEachTenantToItsOwnPoolAndReusesIt() throws Exception {
        HikariDataSource poolA = poolReturning(mock(Connection.class));
        HikariDataSource poolB = poolReturning(mock(Connection.class));
        when(factory.create("demo-a")).thenReturn(poolA);
        when(factory.create("demo-b")).thenReturn(poolB);

        TenantContext.set("demo-a");
        Connection first = router.getConnection();
        Connection second = router.getConnection();
        TenantContext.set("demo-b");
        Connection fromB = router.getConnection();

        assertThat(first).isSameAs(poolA.getConnection());
        assertThat(second).isSameAs(poolA.getConnection());
        assertThat(fromB).isSameAs(poolB.getConnection());
        verify(factory, times(1)).create("demo-a"); // criado no primeiro acesso, reaproveitado depois
        verify(factory, times(1)).create("demo-b");
    }

    @Test
    void manySimultaneousFirstRequestsCreateASinglePool() throws Exception {
        HikariDataSource pool = poolReturning(mock(Connection.class));
        when(factory.create("demo-a")).thenAnswer(invocation -> {
            Thread.sleep(200); // criar um pool abre uma conexão: demora; aumenta a chance de corrida
            return pool;
        });

        int threads = 20;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Connection>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Callable<Connection> request = () -> {
                // Cada thread define o PRÓPRIO contexto: ThreadLocal não é compartilhado.
                TenantContext.set("demo-a");
                try {
                    start.await(); // todas largam juntas
                    return router.getConnection();
                } finally {
                    TenantContext.clear();
                }
            };
            results.add(executor.submit(request));
        }
        start.countDown();
        for (Future<Connection> result : results) {
            assertThat(result.get()).isNotNull();
        }
        executor.shutdown();

        verify(factory, times(1)).create("demo-a");
    }

    @Test
    void aFailedCreationIsNotKeptAndTheNextRequestTriesAgain() throws Exception {
        HikariDataSource pool = poolReturning(mock(Connection.class));
        when(factory.create("demo-a"))
                .thenThrow(new IllegalStateException("banco fora do ar"))
                .thenReturn(pool);
        TenantContext.set("demo-a");

        assertThatThrownBy(router::getConnection)
                .isInstanceOf(TenantUnavailableException.class) // 503, com o motivo na causa
                .hasRootCauseMessage("banco fora do ar");
        assertThat(router.getConnection()).isNotNull();

        verify(factory, times(2)).create("demo-a");
    }

    @Test
    void aDatabaseThatGoesDownAfterThePoolExistsIsUnavailable() throws Exception {
        HikariDataSource pool = mock(HikariDataSource.class);
        SQLException timeout = new SQLTransientConnectionException("tenant-demo-a - Connection is not available");
        when(pool.getConnection()).thenThrow(timeout);
        when(factory.create("demo-a")).thenReturn(pool);
        TenantContext.set("demo-a");

        assertThatThrownBy(router::getConnection)
                .isInstanceOf(TenantUnavailableException.class)
                .hasCause(timeout);
    }

    private static HikariDataSource poolReturning(Connection connection) throws Exception {
        HikariDataSource pool = mock(HikariDataSource.class);
        when(pool.getConnection()).thenReturn(connection);
        return pool;
    }
}
