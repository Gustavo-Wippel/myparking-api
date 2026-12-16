package com.myparking.api.shared.config;

import com.myparking.api.shared.observability.JdbcObservation;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.boot.jpa.EntityManagerFactoryBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;

import javax.sql.DataSource;

/**
 * Unidade de persistência do AUTENTICADOR (cadastro de Empresas), declarada de forma explícita.
 *
 * <p>Por que não deixar o Spring Boot criar sozinho: a autoconfiguração do Boot só cria o
 * DataSource, o EntityManagerFactory e o TransactionManager se não existir nenhum outro do mesmo
 * tipo ({@code @ConditionalOnMissingBean}). Quando a segunda unidade (a das Empresas, roteada)
 * chegar, a autoconfiguração sairia de cena e o autenticador ficaria sem nada. Declarando tudo
 * aqui, a segunda unidade só precisa ser somada.
 *
 * <p>Os beans são {@code @Primary}: quando alguém pede "um DataSource" ou "um TransactionManager"
 * sem dizer qual (o Flyway, o {@code @Transactional} sem nome), recebe o do autenticador.
 */
@Configuration(proxyBeanMethods = false)
@EnableJpaRepositories(
        basePackages = AuthDataSourceConfig.PLATFORM_PACKAGE,
        entityManagerFactoryRef = "authEntityManagerFactory",
        transactionManagerRef = "authTransactionManager")
public class AuthDataSourceConfig {

    /** Só as entidades e os repositórios deste pacote pertencem ao autenticador. */
    static final String PLATFORM_PACKAGE = "com.myparking.api.platform";

    /**
     * Pool de conexões (HikariCP) do autenticador.
     *
     * <p>{@link DataSourceProperties} é o objeto que o Boot já preenche com {@code spring.datasource.*}
     * (url, username, password). O {@code @ConfigurationProperties} aplica por cima as opções
     * específicas do Hikari ({@code spring.datasource.hikari.*}, como o nome do pool).
     *
     * <p>{@code defaultCandidate = false}: ninguém recebe o pool cru por tipo. Quem pede "um DataSource" recebe o
     * {@link #authDataSource}, com o proxy de observação na frente (plano 006, T3.1). O pool fica separado
     * porque o {@code @ConfigurationProperties} liga as propriedades ao objeto que o método devolve: ele tem
     * de ser o próprio Hikari, e não o proxy.
     */
    @Bean(defaultCandidate = false)
    @ConfigurationProperties("spring.datasource.hikari")
    HikariDataSource authPool(DataSourceProperties properties) {
        return properties.initializeDataSourceBuilder()
                .type(HikariDataSource.class)
                .build();
    }

    /**
     * O DataSource do autenticador que a aplicação usa (o JPA, o Flyway): o pool com o proxy de observação na
     * frente. Cada consulta vira um span com {@code jdbc.datasource.name = auth} (ADR 0026).
     */
    @Bean
    @Primary
    DataSource authDataSource(@Qualifier("authPool") HikariDataSource authPool, JdbcObservation jdbc) {
        return jdbc.observe(authPool, "auth");
    }

    /**
     * A "fábrica" de EntityManagers do autenticador, restrita às entidades do pacote {@code platform}.
     *
     * <p>O {@link EntityManagerFactoryBuilder} é fornecido pelo Boot e já carrega as propriedades
     * {@code spring.jpa.*} (ddl-auto, estratégia de nomes, show-sql), que assim continuam valendo
     * para esta unidade.
     */
    @Bean
    @Primary
    LocalContainerEntityManagerFactoryBean authEntityManagerFactory(
            EntityManagerFactoryBuilder builder, DataSource authDataSource) {
        return builder.dataSource(authDataSource)
                .packages(PLATFORM_PACKAGE)
                .persistenceUnit("auth")
                .build();
    }

    /** Transações JPA do autenticador: abre, confirma (commit) ou desfaz (rollback). */
    @Bean
    @Primary
    JpaTransactionManager authTransactionManager(EntityManagerFactory authEntityManagerFactory) {
        return new JpaTransactionManager(authEntityManagerFactory);
    }
}
