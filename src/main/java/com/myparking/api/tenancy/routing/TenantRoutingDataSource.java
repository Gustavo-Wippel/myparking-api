package com.myparking.api.tenancy.routing;

import com.myparking.api.tenancy.TenantContext;
import com.myparking.api.tenancy.TenantUnavailableException;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * O DataSource da unidade de persistência das Empresas (T3.3). Não é um banco: é um PROXY que, a
 * cada pedido de conexão, olha o {@link TenantContext} e repassa para o pool da Empresa da
 * requisição.
 *
 * <pre>
 * Hibernate: "preciso de uma conexão" → getConnection() → determineTargetDataSource()
 *   → TenantContext = "demo-a" → pools["demo-a"] (cria no primeiro acesso) → conexão do parking_demo_a
 * </pre>
 *
 * <p><b>Sem banco padrão (ADR 0002).</b> O {@link AbstractRoutingDataSource} do Spring aceitaria um
 * {@code defaultTargetDataSource} para quando não há chave. Não usamos: sem Empresa no contexto, a
 * resposta é um erro, nunca o banco de "alguma" Empresa.
 *
 * <p><b>Pools sob demanda (decisão a da T3.3).</b> {@link ConcurrentHashMap#computeIfAbsent} garante
 * que, com várias requisições da mesma Empresa chegando juntas, o pool é criado uma vez só. A criação
 * (que abre uma conexão) roda dentro dele: enquanto isso, só as chaves daquele trecho do mapa esperam.
 * Se a criação falhar, nada é guardado, e a próxima requisição tenta de novo (decisão a da T3.3b:
 * sem disjuntor; a Empresa volta assim que o banco volta).
 */
public class TenantRoutingDataSource extends AbstractRoutingDataSource implements DisposableBean {

    private final TenantDataSourceFactory factory;
    private final Map<String, HikariDataSource> pools = new ConcurrentHashMap<>();

    public TenantRoutingDataSource(TenantDataSourceFactory factory) {
        this.factory = factory;
        // O AbstractRoutingDataSource exige o mapa fixo de destinos; o nosso é dinâmico (pools).
        setTargetDataSources(Map.of());
    }

    @Override
    protected Object determineCurrentLookupKey() {
        return TenantContext.current().orElse(null);
    }

    @Override
    protected DataSource determineTargetDataSource() {
        String slug = (String) determineCurrentLookupKey();
        if (slug == null) {
            throw new IllegalStateException(
                    "Acesso ao banco de Empresa sem Empresa definida na requisição (sem fallback, ADR 0002)");
        }
        try {
            return pools.computeIfAbsent(slug, factory::create);
        } catch (TenantUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            // O banco não respondeu ao abrir o pool, ou recusou o login: 503, e nada fica guardado.
            throw new TenantUnavailableException(e);
        }
    }

    /**
     * Com o pool já criado, o banco pode cair depois: o Hikari espera até 5 s e lança uma
     * {@link SQLException}. Ela vira {@link TenantUnavailableException} (503); o Spring a embrulha numa
     * {@code CannotCreateTransactionException}, e o handler global a encontra lá dentro. Sem Empresa
     * no contexto, a {@link IllegalStateException} de {@link #determineTargetDataSource()} passa
     * direto: é erro de programação (500), não indisponibilidade.
     */
    @Override
    public Connection getConnection() throws SQLException {
        DataSource target = determineTargetDataSource();
        try {
            return target.getConnection();
        } catch (SQLException e) {
            throw new TenantUnavailableException(e);
        }
    }

    /** Fecha todos os pools quando a API para: as conexões são devolvidas ao servidor. */
    @Override
    public void destroy() {
        pools.values().forEach(HikariDataSource::close);
        pools.clear();
    }
}
