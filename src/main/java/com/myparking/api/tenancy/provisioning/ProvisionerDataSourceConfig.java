package com.myparking.api.tenancy.provisioning;

import com.myparking.api.shared.observability.JdbcObservation;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;

/**
 * Conexão do {@code parking_provisioner}, o login que cria bancos e logins das Empresas (ADR 0004).
 *
 * <p><b>Sem pool</b> (decisão da T2.4a): o {@link DriverManagerDataSource} abre uma conexão nova a
 * cada {@code getConnection()} e a fecha de verdade no {@code close()}. É a credencial mais
 * poderosa da API e é usada raramente; nenhuma conexão dela fica ociosa no servidor.
 *
 * <p><b>Fora da injeção padrão</b> ({@code defaultCandidate = false}, Spring 6.2+): quem pede
 * "um DataSource" (o JPA e o Flyway do autenticador, o JdbcTemplate) nunca recebe este. Só quem
 * pede pelo nome, com {@code @Qualifier(PROVISIONER_DATA_SOURCE)}, que será o provisionador.
 *
 * <p>Nada se conecta na inicialização: se o servidor das Empresas estiver fora do ar, a API sobe
 * normalmente (ADR 0002) e só o provisionamento falha.
 *
 * <p><b>Com o proxy de observação</b> (plano 006, T3.1; ADR 0026): os comandos do provisionamento (CREATE
 * DATABASE, CREATE ROLE) aparecem na cascata do cadastro da Empresa, com {@code jdbc.datasource.name =
 * provisioner}. O proxy repassa o {@code unwrap(PGConnection.class)}, que define a senha em hash.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ProvisioningProperties.class)
public class ProvisionerDataSourceConfig {

    public static final String PROVISIONER_DATA_SOURCE = "provisionerDataSource";

    @Bean(name = PROVISIONER_DATA_SOURCE, defaultCandidate = false)
    DataSource provisionerDataSource(ProvisioningProperties properties, JdbcObservation jdbc) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                properties.jdbcUrl(properties.adminDatabase()),
                properties.username(),
                properties.password());
        dataSource.setDriverClassName("org.postgresql.Driver");
        return jdbc.observe(dataSource, "provisioner");
    }
}
