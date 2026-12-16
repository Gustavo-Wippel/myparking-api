package com.myparking.api.shared.config;

import com.myparking.api.tenancy.TenancySettings;
import com.myparking.api.tenancy.routing.TenantDataSourceFactory;
import com.myparking.api.tenancy.routing.TenantRoutingDataSource;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.jpa.EntityManagerFactoryBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;

import java.util.Map;

/**
 * Unidade de persistência das EMPRESAS (T3.3): as entidades do pacote {@code tenant}, sobre o
 * {@link TenantRoutingDataSource}. A do autenticador ({@link AuthDataSourceConfig}) continua sendo a
 * {@code @Primary}; esta só é usada por quem pede pelo nome (os repositórios do pacote tenant).
 *
 * <p><b>O Hibernate sem banco na inicialização.</b> Por padrão, ao subir, o Hibernate abre uma
 * conexão para ler os metadados do banco (versão, recursos) e, com {@code ddl-auto: validate}, para
 * conferir as tabelas. Aqui não existe "o banco": na inicialização não há Empresa no contexto, e o
 * roteador recusaria. Por isso:
 * <ul>
 *   <li>{@code hibernate.boot.allow_jdbc_metadata_access=false}: não consulta o banco ao subir;</li>
 *   <li>{@code hibernate.dialect} explícito: o dialeto que ele descobriria pela conexão;</li>
 *   <li>{@code hibernate.hbm2ddl.auto=none}: as tabelas das Empresas são do Flyway (T2.4c e T3.4),
 *       e não há como validar N bancos de uma vez ao subir.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@EnableJpaRepositories(
        basePackages = TenantDataSourceConfig.TENANT_PACKAGE,
        entityManagerFactoryRef = "tenantEntityManagerFactory",
        transactionManagerRef = "tenantTransactionManager")
public class TenantDataSourceConfig {

    /** Entidades e repositórios que vivem no banco de cada Empresa. */
    static final String TENANT_PACKAGE = "com.myparking.api.tenant";

    /**
     * {@code defaultCandidate = false}: quem pede "um DataSource" sem nome nunca recebe este por
     * engano (o mesmo cuidado do provisionador, T2.4a).
     */
    @Bean(defaultCandidate = false)
    TenantRoutingDataSource tenantDataSource(TenantDataSourceFactory factory, TenancySettings settings) {
        return new TenantRoutingDataSource(factory, settings);
    }

    @Bean
    LocalContainerEntityManagerFactoryBean tenantEntityManagerFactory(
            EntityManagerFactoryBuilder builder,
            @Qualifier("tenantDataSource") TenantRoutingDataSource tenantDataSource) {
        return builder.dataSource(tenantDataSource)
                .packages(TENANT_PACKAGE)
                .persistenceUnit("tenant")
                .properties(Map.of(
                        "hibernate.boot.allow_jdbc_metadata_access", "false",
                        "hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect",
                        "hibernate.hbm2ddl.auto", "none"))
                .build();
    }

    @Bean
    JpaTransactionManager tenantTransactionManager(
            @Qualifier("tenantEntityManagerFactory") EntityManagerFactory tenantEntityManagerFactory) {
        return new JpaTransactionManager(tenantEntityManagerFactory);
    }
}
