package com.myparking.api.tenancy.routing;

import com.myparking.api.tenancy.TenantContext;
import com.myparking.api.tenancy.TenantUnavailableException;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * O cache de pools (ADR 0022), com a fábrica simulada: o que importa aqui é QUANDO um pool é criado e
 * fechado, e quem espera por quem. A conexão de verdade com o Postgres é coberta pelos testes de integração.
 */
class TenantRoutingDataSourceTest {

    private static final Duration IDLE_EXPIRY = Duration.ofMinutes(10);

    private final TenantDataSourceFactory factory = mock(TenantDataSourceFactory.class);
    private final ScheduledExecutorService housekeeping = Executors.newSingleThreadScheduledExecutor();
    private final FakeTicker ticker = new FakeTicker();
    private final List<TenantRoutingDataSource> created = new ArrayList<>();

    @AfterEach
    void stop() {
        created.forEach(TenantRoutingDataSource::destroy);
        housekeeping.shutdownNow();
    }

    @Test
    void concurrentRequestsForTheSameTenantCreateASinglePool() throws Exception {
        HikariDataSource pool = idlePool();
        when(factory.create("a")).thenAnswer(invocation -> {
            Thread.sleep(200); // a criação demora: todas as threads chegam enquanto ela roda
            return pooled(pool);
        });
        TenantRoutingDataSource routing = routing(Executors.newFixedThreadPool(4), Duration.ofSeconds(5));

        ExecutorService requests = Executors.newFixedThreadPool(20);
        List<Future<Object>> results = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            results.add(requests.submit(() -> TenantContext.callAs("a", routing::determineTargetDataSource)));
        }
        for (Future<Object> result : results) {
            assertThat(result.get(5, TimeUnit.SECONDS)).isSameAs(pool);
        }
        requests.shutdown();

        verify(factory, times(1)).create("a");
    }

    /** O M4 da revisão: com o computeIfAbsent, a criação lenta de uma Empresa podia segurar outra. */
    @Test
    void aSlowTenantDoesNotDelayAnother() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        HikariDataSource slowPool = idlePool();
        HikariDataSource fastPool = idlePool();
        when(factory.create("lenta")).thenAnswer(invocation -> {
            release.await(10, TimeUnit.SECONDS);
            return pooled(slowPool);
        });
        when(factory.create("rapida")).thenReturn(pooled(fastPool));
        TenantRoutingDataSource routing = routing(Executors.newFixedThreadPool(4), Duration.ofSeconds(5));

        ExecutorService other = Executors.newSingleThreadExecutor();
        Future<Object> slow = other.submit(() -> TenantContext.callAs("lenta", routing::determineTargetDataSource));
        Thread.sleep(100); // a criação da lenta já está em andamento

        long start = System.nanoTime();
        Object fast = TenantContext.callAs("rapida", routing::determineTargetDataSource);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertThat(fast).isSameAs(fastPool);
        assertThat(elapsedMillis).as("a rápida não espera a lenta").isLessThan(1_000);
        release.countDown();
        assertThat(slow.get(5, TimeUnit.SECONDS)).isSameAs(slowPool);
        other.shutdown();
    }

    @Test
    void aFailedCreationIsNotKeptAndTheNextRequestTriesAgain() {
        HikariDataSource pool = idlePool();
        when(factory.create("a"))
                .thenThrow(new RuntimeException("Connection refused"))
                .thenReturn(pooled(pool));
        TenantRoutingDataSource routing = routing(Runnable::run, Duration.ofSeconds(5));

        assertThatThrownBy(() -> TenantContext.callAs("a", routing::determineTargetDataSource))
                .isInstanceOf(TenantUnavailableException.class)
                .hasRootCauseMessage("Connection refused");
        assertThat(TenantContext.callAs("a", routing::determineTargetDataSource)).isSameAs(pool);
    }

    /** A exceção da fábrica chega ao handler global como era, sem o CompletionException do join. */
    @Test
    void anUnavailableTenantKeepsItsOwnException() {
        TenantUnavailableException integrity = new TenantUnavailableException(new IllegalStateException("integridade"));
        when(factory.create("a")).thenThrow(integrity);
        TenantRoutingDataSource routing = routing(Runnable::run, Duration.ofSeconds(5));

        assertThatThrownBy(() -> TenantContext.callAs("a", routing::determineTargetDataSource)).isSameAs(integrity);
    }

    @Test
    void anIdlePoolIsClosedAfterTheExpiryAndRecreatedOnTheNextRequest() {
        HikariDataSource first = idlePool();
        HikariDataSource second = idlePool();
        when(factory.create("a")).thenReturn(pooled(first), pooled(second));
        TenantRoutingDataSource routing = routing(Runnable::run, Duration.ofSeconds(5));

        TenantContext.callAs("a", routing::determineTargetDataSource);
        ticker.advance(IDLE_EXPIRY.plusSeconds(1));
        routing.cleanUp();

        verify(first).close();
        assertThat(routing.size()).isZero();
        assertThat(TenantContext.callAs("a", routing::determineTargetDataSource)).isSameAs(second);
    }

    @Test
    void aPoolInUseIsClosedOnlyAfterItsConnectionsReturn() {
        HikariDataSource pool = mock(HikariDataSource.class);
        HikariPoolMXBean bean = mock(HikariPoolMXBean.class);
        when(pool.getHikariPoolMXBean()).thenReturn(bean);
        when(bean.getActiveConnections()).thenReturn(1, 1, 0); // em uso, em uso, devolvida
        when(factory.create("a")).thenReturn(pooled(pool));
        TenantRoutingDataSource routing = routing(Runnable::run, Duration.ofMillis(300));

        TenantContext.callAs("a", routing::determineTargetDataSource);
        ticker.advance(IDLE_EXPIRY.plusSeconds(1));
        routing.cleanUp();

        verify(pool, never()).close(); // o close() do Hikari abortaria a transação em andamento
        verify(pool, timeout(3_000)).close();
    }

    /** A janela do despejo: o pool foi fechado entre o "pegar o pool" e o "pegar a conexão". */
    @Test
    void aPoolClosedInTheMeantimeIsReplacedOnce() throws SQLException {
        HikariDataSource closed = idlePool();
        when(closed.getConnection()).thenThrow(new SQLException("HikariDataSource tenant-a has been closed."));
        when(closed.isClosed()).thenReturn(true);
        HikariDataSource fresh = idlePool();
        Connection connection = mock(Connection.class);
        when(fresh.getConnection()).thenReturn(connection);
        when(factory.create("a")).thenReturn(pooled(closed), pooled(fresh));
        TenantRoutingDataSource routing = routing(Runnable::run, Duration.ofSeconds(5));

        assertThat(TenantContext.callAs("a", () -> getConnection(routing))).isSameAs(connection);
    }

    @Test
    void withoutATenantThereIsNoFallbackDatabase() {
        TenantRoutingDataSource routing = routing(Runnable::run, Duration.ofSeconds(5));

        assertThatThrownBy(routing::getConnection)
                .isInstanceOf(IllegalStateException.class) // erro de programação (500), não 503
                .hasMessageContaining("sem fallback");
        verify(factory, never()).create(org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void routesEachTenantToItsOwnPoolAndReusesIt() throws SQLException {
        HikariDataSource poolA = idlePool();
        HikariDataSource poolB = idlePool();
        Connection fromA = mock(Connection.class);
        Connection fromB = mock(Connection.class);
        when(poolA.getConnection()).thenReturn(fromA);
        when(poolB.getConnection()).thenReturn(fromB);
        when(factory.create("demo-a")).thenReturn(pooled(poolA));
        when(factory.create("demo-b")).thenReturn(pooled(poolB));
        TenantRoutingDataSource routing = routing(Runnable::run, Duration.ofSeconds(5));

        assertThat(TenantContext.callAs("demo-a", () -> getConnection(routing))).isSameAs(fromA);
        assertThat(TenantContext.callAs("demo-a", () -> getConnection(routing))).isSameAs(fromA);
        assertThat(TenantContext.callAs("demo-b", () -> getConnection(routing))).isSameAs(fromB);
        verify(factory, times(1)).create("demo-a"); // criado no primeiro acesso, reaproveitado depois
    }

    /** Com o pool já criado, o banco cai: o Hikari espera 5 s e desiste. Pool aberto: 503, sem nova tentativa. */
    @Test
    void aDatabaseThatGoesDownAfterThePoolExistsIsUnavailable() throws SQLException {
        HikariDataSource pool = idlePool();
        SQLException timeout = new java.sql.SQLTransientConnectionException("tenant-a - Connection is not available");
        when(pool.getConnection()).thenThrow(timeout);
        when(factory.create("a")).thenReturn(pooled(pool));
        TenantRoutingDataSource routing = routing(Runnable::run, Duration.ofSeconds(5));

        assertThatThrownBy(() -> TenantContext.callAs("a", () -> getConnection(routing)))
                .isInstanceOf(TenantUnavailableException.class)
                .hasCause(timeout);
        verify(factory, times(1)).create("a");
    }

    private TenantRoutingDataSource routing(java.util.concurrent.Executor executor, Duration retryCloseEvery) {
        TenantRoutingDataSource routing = new TenantRoutingDataSource(
                factory, IDLE_EXPIRY, ticker, executor, housekeeping, retryCloseEvery);
        created.add(routing);
        return routing;
    }

    /** O pool simulado nas duas faces do {@link TenantPool}: aqui não há proxy de observação. */
    private static TenantPool pooled(HikariDataSource pool) {
        return new TenantPool(pool, pool);
    }

    private static HikariDataSource idlePool() {
        HikariDataSource pool = mock(HikariDataSource.class);
        HikariPoolMXBean bean = mock(HikariPoolMXBean.class);
        when(pool.getHikariPoolMXBean()).thenReturn(bean);
        when(bean.getActiveConnections()).thenReturn(0);
        return pool;
    }

    private static Connection getConnection(TenantRoutingDataSource routing) {
        try {
            return routing.getConnection();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Um relógio que só anda quando o teste manda: testa 10 minutos sem esperar 10 minutos. */
    private static final class FakeTicker implements com.github.benmanes.caffeine.cache.Ticker {
        private final AtomicLong nanos = new AtomicLong();

        @Override
        public long read() {
            return nanos.get();
        }

        void advance(Duration duration) {
            nanos.addAndGet(duration.toNanos());
        }
    }
}
