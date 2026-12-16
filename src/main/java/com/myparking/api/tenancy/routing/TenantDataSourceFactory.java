package com.myparking.api.tenancy.routing;

import com.myparking.api.platform.TenantConnectionView;
import com.myparking.api.shared.observability.JdbcObservation;
import com.myparking.api.tenancy.TenancySettings;
import com.myparking.api.tenancy.TenantAvailability;
import com.myparking.api.tenancy.TenantRegistry;
import com.myparking.api.tenancy.TenantUnavailableException;
import com.myparking.api.tenancy.crypto.CredentialCipher;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.metrics.micrometer.MicrometerMetricsTrackerFactory;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Cria o pool de conexões (HikariCP) do banco de UMA Empresa, com os dados do cadastro (T3.3).
 *
 * <p>Valores escolhidos com o Gustavo:
 * <ul>
 *   <li>no máximo {@value #MAX_POOL_SIZE} conexões por instância: o {@code CONNECTION LIMIT} do login da
 *       aplicação é {@code N instâncias × pool + folga} ({@link TenancySettings}, ADR 0022);</li>
 *   <li>mínimo de 0 paradas e fechamento depois de 2 minutos sem uso: uma Empresa sem movimento não
 *       ocupa conexão no servidor;</li>
 *   <li>espera de 5 segundos por uma conexão: um banco fora do ar não pendura a requisição pelos
 *       30 segundos padrão (lição da T3.2).</li>
 * </ul>
 *
 * <p>A senha é decifrada aqui e entregue só ao Hikari; ela nunca vai para o log. Antes de entregar o
 * pool, confere de quem é o banco ({@link #verifyIntegrity}, T3.3b).
 *
 * <p>O pool sai com o proxy de observação na frente ({@link TenantPool}, plano 006, T3.1): cada consulta da
 * Empresa vira um span com {@code jdbc.datasource.name = tenant-<slug>}. O proxy fica em cada pool, e não no
 * roteador (ADR 0026).
 *
 * <p>Cada pool publica as métricas dele no {@link MeterRegistry} ({@code hikaricp_connections_*} com
 * {@code pool=tenant-<slug>}, plano 006, T3.2). O {@code close()} do Hikari tira essas métricas do registro: um
 * pool despejado pelo cache (ADR 0022) não deixa uma série "fantasma" parada no último valor.
 */
@Component
public class TenantDataSourceFactory implements DisposableBean {

    static final int MAX_POOL_SIZE = TenancySettings.POOL_SIZE;
    static final Duration IDLE_TIMEOUT = TenancySettings.CONNECTION_IDLE_TIMEOUT;
    static final Duration CONNECTION_TIMEOUT = Duration.ofSeconds(5);

    private static final Logger log = LoggerFactory.getLogger(TenantDataSourceFactory.class);

    private final TenantRegistry registry;
    private final CredentialCipher cipher;
    private final TenantAvailability availability;
    private final JdbcObservation jdbc;
    private final MicrometerMetricsTrackerFactory metrics;

    /**
     * A thread de manutenção compartilhada (ADR 0022). Sem ela, cada {@code HikariDataSource} cria a sua
     * ({@code ScheduledThreadPoolExecutor} de 1 thread): N Empresas acessadas, N threads. Uma thread dá conta
     * de todos: a cada 30 s, cada pool só confere as conexões paradas. Daemon: não segura a JVM ao parar.
     */
    private final ScheduledExecutorService housekeeping = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("tenant-pools-housekeeper").daemon().factory());

    public TenantDataSourceFactory(TenantRegistry registry, CredentialCipher cipher,
                                   TenantAvailability availability, JdbcObservation jdbc,
                                   MeterRegistry meterRegistry) {
        this.registry = registry;
        this.cipher = cipher;
        this.availability = availability;
        this.jdbc = jdbc;
        this.metrics = new MicrometerMetricsTrackerFactory(meterRegistry);
    }

    /** A mesma thread agenda as novas tentativas de fechar um pool despejado ainda em uso. */
    ScheduledExecutorService housekeeping() {
        return housekeeping;
    }

    /**
     * O Spring destrói antes quem depende desta fábrica (o {@link TenantRoutingDataSource}, que fecha os
     * pools); só depois a thread de manutenção é desligada.
     */
    @Override
    public void destroy() {
        housekeeping.shutdownNow();
    }

    /**
     * Monta e abre o pool. O Hikari já abre a primeira conexão no construtor (fail fast): se o banco
     * não responder ou a senha não servir, a exceção sai daqui e nenhum pool é guardado.
     */
    public TenantPool create(String slug) {
        TenantConnectionView connection = registry.findConnection(slug)
                .orElseThrow(() -> new IllegalStateException("Empresa sem cadastro: " + slug));
        if (connection.dbPasswordEncrypted() == null) {
            // Só uma Empresa ACTIVE tem senha; o TenantFilter não deixa chegar aqui com outra.
            throw new IllegalStateException("Empresa sem senha de banco (não está ACTIVE): " + slug);
        }

        HikariConfig config = new HikariConfig();
        config.setPoolName("tenant-" + slug);
        // logServerErrorDetail=false: a placa ou o nome que violou uma restrição não vai para a exceção, nem
        // dela para o log e o span (plano 006, T2.3).
        config.setJdbcUrl(connection.jdbcUrl() + "?ApplicationName=myparking-tenant&logServerErrorDetail=false");
        config.setUsername(connection.dbUsername());
        config.setPassword(cipher.decrypt(connection.dbPasswordEncrypted(), slug));
        config.setMaximumPoolSize(MAX_POOL_SIZE);
        config.setMinimumIdle(0);
        config.setIdleTimeout(IDLE_TIMEOUT.toMillis());
        config.setConnectionTimeout(CONNECTION_TIMEOUT.toMillis());
        // Uma thread de manutenção para TODOS os pools (ADR 0022), em vez de uma por Empresa. O Hikari
        // não desliga um executor que ele não criou: quem desliga é o destroy() desta fábrica.
        config.setScheduledExecutor(housekeeping);
        // As métricas do pool (ativas, ociosas, pendentes, tempo de espera, timeouts) com a tag pool=tenant-<slug>.
        config.setMetricsTrackerFactory(metrics);

        HikariDataSource pool = new HikariDataSource(config);
        // A verificação passa pelo proxy: ela aparece na cascata da requisição que criou o pool.
        DataSource observed = jdbc.observe(pool, config.getPoolName());
        try {
            verifyIntegrity(observed, slug, connection.dbName());
        } catch (RuntimeException e) {
            pool.close(); // devolve a conexão já aberta; o pool não é guardado
            throw e;
        }
        log.info("Pool {} criado e verificado ({}:{}/{}, até {} conexões)", config.getPoolName(),
                connection.dbHost(), connection.dbPort(), connection.dbName(), MAX_POOL_SIZE);
        return new TenantPool(pool, observed);
    }

    /**
     * Verificação de integridade (P2): o banco precisa "dizer" que é desta Empresa. Protege contra um
     * cadastro que aponta para o banco errado (erro manual, restore trocado): sem isto, a Empresa A
     * receberia os dados da B, o pior incidente possível em multi-tenant.
     *
     * <ul>
     *   <li>Não bateu (ou a linha não existe): ERROR no log, a Empresa fica indisponível nesta
     *       instância até a próxima inicialização ({@link TenantAvailability}, ADR 0006) e sai 503.</li>
     *   <li>Falhou a consulta (ex.: o banco caiu no meio): só 503; a próxima requisição tenta de
     *       novo, porque não se sabe se o banco é o errado.</li>
     * </ul>
     */
    void verifyIntegrity(DataSource pool, String slug, String dbName) {
        String owner;
        try (Connection c = pool.getConnection();
             PreparedStatement statement = c.prepareStatement(
                     "select tenant_slug from tenant_metadata where id");
             ResultSet result = statement.executeQuery()) {
            owner = result.next() ? result.getString(1) : null;
        } catch (SQLException e) {
            throw new TenantUnavailableException(e);
        }
        if (!slug.equals(owner)) {
            availability.markUnavailable(slug);
            log.error("INTEGRIDADE: o cadastro da Empresa {} aponta para o banco {}, que pertence a \"{}\". "
                    + "Empresa indisponível nesta instância até a próxima inicialização. Corrija o cadastro.",
                    slug, dbName, owner);
            throw new TenantUnavailableException(new IllegalStateException(
                    "Falha na verificação de integridade do banco da Empresa " + slug));
        }
    }
}
