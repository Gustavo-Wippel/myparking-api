package com.myparking.api.tenancy.routing;

import com.myparking.api.platform.TenantConnectionView;
import com.myparking.api.tenancy.TenantRegistry;
import com.myparking.api.tenancy.crypto.CredentialCipher;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Cria o pool de conexões (HikariCP) do banco de UMA Empresa, com os dados do cadastro (T3.3).
 *
 * <p>Valores escolhidos com o Gustavo:
 * <ul>
 *   <li>no máximo {@value #MAX_POOL_SIZE} conexões: abaixo do {@code CONNECTION LIMIT 10} do login
 *       (P1), com folga para o Flyway (T3.4) e um {@code psql} de emergência;</li>
 *   <li>mínimo de 0 paradas e fechamento depois de 2 minutos sem uso: uma Empresa sem movimento não
 *       ocupa conexão no servidor;</li>
 *   <li>espera de 5 segundos por uma conexão: um banco fora do ar não pendura a requisição pelos
 *       30 segundos padrão (lição da T3.2).</li>
 * </ul>
 *
 * <p>A senha é decifrada aqui e entregue só ao Hikari; ela nunca vai para o log.
 */
@Component
public class TenantDataSourceFactory {

    static final int MAX_POOL_SIZE = 5;
    static final Duration IDLE_TIMEOUT = Duration.ofMinutes(2);
    static final Duration CONNECTION_TIMEOUT = Duration.ofSeconds(5);

    private static final Logger log = LoggerFactory.getLogger(TenantDataSourceFactory.class);

    private final TenantRegistry registry;
    private final CredentialCipher cipher;

    public TenantDataSourceFactory(TenantRegistry registry, CredentialCipher cipher) {
        this.registry = registry;
        this.cipher = cipher;
    }

    /**
     * Monta e abre o pool. O Hikari já abre a primeira conexão no construtor (fail fast): se o banco
     * não responder ou a senha não servir, a exceção sai daqui e nenhum pool é guardado.
     */
    public HikariDataSource create(String slug) {
        TenantConnectionView connection = registry.findConnection(slug)
                .orElseThrow(() -> new IllegalStateException("Empresa sem cadastro: " + slug));
        if (connection.dbPasswordEncrypted() == null) {
            // Só uma Empresa ACTIVE tem senha; o TenantFilter não deixa chegar aqui com outra.
            throw new IllegalStateException("Empresa sem senha de banco (não está ACTIVE): " + slug);
        }

        HikariConfig config = new HikariConfig();
        config.setPoolName("tenant-" + slug);
        config.setJdbcUrl("jdbc:postgresql://" + connection.dbHost() + ":" + connection.dbPort() + "/"
                + connection.dbName() + "?ApplicationName=myparking-tenant");
        config.setUsername(connection.dbUsername());
        config.setPassword(cipher.decrypt(connection.dbPasswordEncrypted(), slug));
        config.setMaximumPoolSize(MAX_POOL_SIZE);
        config.setMinimumIdle(0);
        config.setIdleTimeout(IDLE_TIMEOUT.toMillis());
        config.setConnectionTimeout(CONNECTION_TIMEOUT.toMillis());

        HikariDataSource pool = new HikariDataSource(config);
        log.info("Pool {} criado ({}:{}/{}, até {} conexões)", config.getPoolName(), connection.dbHost(),
                connection.dbPort(), connection.dbName(), MAX_POOL_SIZE);
        return pool;
    }
}
