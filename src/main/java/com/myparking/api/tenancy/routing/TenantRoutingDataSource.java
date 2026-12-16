package com.myparking.api.tenancy.routing;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.RemovalCause;
import com.github.benmanes.caffeine.cache.Scheduler;
import com.github.benmanes.caffeine.cache.Ticker;
import com.myparking.api.tenancy.TenancySettings;
import com.myparking.api.tenancy.TenantContext;
import com.myparking.api.tenancy.TenantUnavailableException;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * O DataSource da unidade de persistência das Empresas (T3.3 do plano 001). Não é um banco: é um PROXY
 * que, a cada pedido de conexão, olha o {@link TenantContext} e repassa para o pool da Empresa da
 * requisição.
 *
 * <pre>
 * Hibernate: "preciso de uma conexão" → getConnection() → poolFor("demo-a")
 *   → cache["demo-a"] (cria no primeiro acesso, fora da trava) → conexão do parking_demo_a_app
 * </pre>
 *
 * <p><b>Sem banco padrão (ADR 0002).</b> O {@link AbstractRoutingDataSource} do Spring aceitaria um
 * {@code defaultTargetDataSource} para quando não há chave. Não usamos: sem Empresa no contexto, a
 * resposta é um erro, nunca o banco de "alguma" Empresa.
 *
 * <p><b>Os pools num cache com despejo (ADR 0022).</b> Um {@link AsyncCache} do Caffeine:
 * <ul>
 *   <li><b>criação fora da trava (M4):</b> o cache guarda na hora uma "promessa" ({@link CompletableFuture})
 *       e cria o pool numa thread virtual. Quem chega junto para a MESMA Empresa espera a mesma promessa
 *       (um pool só); as OUTRAS Empresas não esperam nada. Antes, o pool era criado dentro do
 *       {@code computeIfAbsent} de um {@code ConcurrentHashMap}, com I/O (até uns 10 s), e enquanto isso
 *       outras Empresas no mesmo trecho do mapa esperavam. O {@code Cache.get} comum do Caffeine teria o
 *       mesmo problema: ele também roda a função dentro da trava;</li>
 *   <li><b>falha não fica guardada:</b> uma promessa que falha sai do cache sozinha, e a próxima requisição
 *       tenta de novo (decisão a da T3.3b: sem disjuntor; a Empresa volta assim que o banco volta);</li>
 *   <li><b>despejo (M3):</b> um pool sem uso por {@code poolIdleExpiry} sai do cache e é fechado. O
 *       {@code close()} do Hikari ABORTA as conexões em uso, então o pool só é fechado sem nenhuma conexão
 *       emprestada; com conexão em uso, a tentativa se repete a cada {@link #RETRY_CLOSE_EVERY}.</li>
 * </ul>
 */
public class TenantRoutingDataSource extends AbstractRoutingDataSource implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(TenantRoutingDataSource.class);

    /** De quanto em quanto tempo tenta de novo fechar um pool despejado que ainda tem conexão em uso. */
    static final Duration RETRY_CLOSE_EVERY = Duration.ofSeconds(5);

    /**
     * Desiste de esperar depois de tantas tentativas (5 min com o intervalo padrão) e fecha mesmo assim:
     * uma conexão emprestada há minutos, num pool sem nenhum outro uso, é uma conexão esquecida (bug).
     */
    static final int MAX_CLOSE_ATTEMPTS = 60;

    private final TenantDataSourceFactory factory;
    private final ScheduledExecutorService housekeeping;
    private final Duration retryCloseEvery;
    private final Duration idleExpiry;
    private final ExecutorService ownedExecutor;
    private final AsyncCache<String, HikariDataSource> pools;
    private volatile boolean shuttingDown;

    public TenantRoutingDataSource(TenantDataSourceFactory factory, TenancySettings settings) {
        this(factory, settings.poolIdleExpiry(), Ticker.systemTicker(),
                // Thread virtual: a criação do pool espera rede (autenticador, Postgres). Uma thread virtual
                // parada na rede não ocupa uma thread do sistema operacional.
                Executors.newVirtualThreadPerTaskExecutor(), factory.housekeeping(), RETRY_CLOSE_EVERY);
    }

    /** Para os testes: relógio falso, executor síncrono e intervalo de nova tentativa curto. */
    TenantRoutingDataSource(TenantDataSourceFactory factory, Duration idleExpiry, Ticker ticker, Executor executor,
                            ScheduledExecutorService housekeeping, Duration retryCloseEvery) {
        this.factory = factory;
        this.housekeeping = housekeeping;
        this.retryCloseEvery = retryCloseEvery;
        this.idleExpiry = idleExpiry;
        this.ownedExecutor = executor instanceof ExecutorService service ? service : null;
        this.pools = Caffeine.newBuilder()
                .expireAfterAccess(idleExpiry)
                .ticker(ticker)
                .executor(executor)
                // Sem um agendador, o Caffeine só despeja quando o cache é usado: uma API sem movimento
                // nunca fecharia os pools. Com ele, o despejo acontece na hora em que o prazo vence.
                .scheduler(Scheduler.forScheduledExecutorService(housekeeping))
                .removalListener(this::onRemoval)
                .buildAsync();
        // O AbstractRoutingDataSource exige o mapa fixo de destinos; o nosso é dinâmico (o cache).
        setTargetDataSources(Map.of());
    }

    @Override
    protected Object determineCurrentLookupKey() {
        return TenantContext.current().orElse(null);
    }

    @Override
    protected DataSource determineTargetDataSource() {
        return poolFor(currentSlug());
    }

    /**
     * Com o pool já criado, o banco pode cair depois: o Hikari espera até 5 s e lança uma
     * {@link SQLException}. Ela vira {@link TenantUnavailableException} (503); o Spring a embrulha numa
     * {@code CannotCreateTransactionException}, e o handler global a encontra lá dentro. Sem Empresa
     * no contexto, a {@link IllegalStateException} de {@link #currentSlug()} passa direto: é erro de
     * programação (500), não indisponibilidade.
     *
     * <p><b>A janela do despejo:</b> uma requisição pode pegar o pool um instante antes de ele ser despejado
     * e fechado. Se a conexão falha porque o pool já está fechado, tenta UMA vez com um pool novo.
     */
    @Override
    public Connection getConnection() throws SQLException {
        String slug = currentSlug();
        HikariDataSource pool = poolFor(slug);
        try {
            return pool.getConnection();
        } catch (SQLException e) {
            if (!pool.isClosed()) {
                throw new TenantUnavailableException(e);
            }
            pools.synchronous().asMap().remove(slug, pool); // se ainda for ele no cache
            try {
                return poolFor(slug).getConnection();
            } catch (SQLException again) {
                throw new TenantUnavailableException(again);
            }
        }
    }

    private String currentSlug() {
        String slug = (String) determineCurrentLookupKey();
        if (slug == null) {
            throw new IllegalStateException(
                    "Acesso ao banco de Empresa sem Empresa definida na requisição (sem fallback, ADR 0002)");
        }
        return slug;
    }

    /**
     * O pool da Empresa, criando-o se preciso. O MDC (o {@code requestId}) vai junto para a thread que cria
     * o pool: o log "Pool criado" continua ligado à requisição que o causou.
     */
    private HikariDataSource poolFor(String slug) {
        Map<String, String> context = MDC.getCopyOfContextMap();
        CompletableFuture<HikariDataSource> pool = pools.get(slug, (key, executor) ->
                CompletableFuture.supplyAsync(() -> withContext(context, () -> factory.create(key)), executor));
        try {
            return pool.join();
        } catch (CompletionException | CancellationException e) {
            // O join embrulha a exceção da criação; o handler global precisa da original.
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof TenantUnavailableException unavailable) {
                throw unavailable;
            }
            // O banco não respondeu ao abrir o pool, ou recusou o login: 503, e nada fica guardado.
            throw new TenantUnavailableException(cause);
        }
    }

    private static <T> T withContext(Map<String, String> context, java.util.function.Supplier<T> action) {
        if (context == null) {
            return action.get();
        }
        MDC.setContextMap(context);
        try {
            return action.get();
        } finally {
            MDC.clear();
        }
    }

    /** Chamado pelo Caffeine, fora da trava, depois que o pool saiu do cache. */
    private void onRemoval(String slug, HikariDataSource pool, RemovalCause cause) {
        if (pool != null) {
            closeWhenIdle(slug, pool, cause, 1);
        }
    }

    private void closeWhenIdle(String slug, HikariDataSource pool, RemovalCause cause, int attempt) {
        int active = activeConnections(pool);
        if (active == 0 || shuttingDown || attempt >= MAX_CLOSE_ATTEMPTS) {
            pool.close();
            if (active > 0) {
                log.warn("Pool {} fechado com {} conexão(ões) em uso depois de {} tentativas: conexão esquecida?",
                        pool.getPoolName(), active, attempt);
            } else {
                log.info("Pool {} fechado ({})", pool.getPoolName(), reason(cause));
            }
            return;
        }
        try {
            housekeeping.schedule(() -> closeWhenIdle(slug, pool, cause, attempt + 1),
                    retryCloseEvery.toMillis(), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            pool.close(); // a API está parando
        }
    }

    private String reason(RemovalCause cause) {
        return cause == RemovalCause.EXPIRED
                ? "sem uso há " + idleExpiry.toMinutes() + " min"
                : "removido do cache: " + cause;
    }

    private static int activeConnections(HikariDataSource pool) {
        HikariPoolMXBean bean = pool.getHikariPoolMXBean();
        return bean == null ? 0 : bean.getActiveConnections();
    }

    /** Para os testes: roda agora a manutenção do cache (o despejo do que venceu). */
    void cleanUp() {
        pools.synchronous().cleanUp();
    }

    /** Para os testes: quantos pools estão no cache. */
    long size() {
        return pools.synchronous().estimatedSize();
    }

    /** Fecha todos os pools quando a API para: as conexões são devolvidas ao servidor. */
    @Override
    public void destroy() {
        shuttingDown = true;
        List<HikariDataSource> open = new ArrayList<>(pools.synchronous().asMap().values());
        open.forEach(HikariDataSource::close);
        pools.synchronous().invalidateAll();
        if (ownedExecutor != null) {
            ownedExecutor.shutdown();
        }
    }
}
