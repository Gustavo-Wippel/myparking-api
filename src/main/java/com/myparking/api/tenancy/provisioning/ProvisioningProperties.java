package com.myparking.api.tenancy.provisioning;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuração do provisionamento ({@code myparking.provisioning.*}): onde fica o servidor das
 * Empresas e com qual login a API cria bancos e logins (ADR 0004).
 *
 * <p>{@code @ConfigurationProperties} em vez de vários {@code @Value}: os campos ficam agrupados,
 * tipados ({@code port} já é um int) e validados na inicialização ({@code @Validated}). Se faltar
 * algo, a API não sobe, e a mensagem aponta exatamente a propriedade.
 *
 * @param host          servidor das Empresas (no dev, localhost)
 * @param port          porta desse servidor (no dev, 5433)
 * @param adminDatabase banco ao qual o provisionador se conecta para criar os outros
 * @param username      o login com CREATEDB e CREATEROLE (parking_provisioner)
 * @param password      senha desse login (variável PROVISIONER_DB_PASSWORD)
 */
@Validated
@ConfigurationProperties("myparking.provisioning")
public record ProvisioningProperties(
        @NotBlank String host,
        @Min(1) @Max(65535) int port,
        @NotBlank String adminDatabase,
        @NotBlank String username,
        @NotBlank String password) {

    /**
     * Fail fast sem abrir conexão: o Binder do Spring Boot entrega o texto "${VARIAVEL}" literal
     * quando a variável não existe (achado da T0.2). Aqui isso vira erro na inicialização.
     * A mensagem cita a propriedade, nunca o valor.
     */
    public ProvisioningProperties {
        requireResolved("host", host);
        requireResolved("admin-database", adminDatabase);
        requireResolved("username", username);
        requireResolved("password", password);
    }

    /** URL JDBC de um banco deste servidor. O ApplicationName aparece na pg_stat_activity. */
    public String jdbcUrl(String database) {
        return "jdbc:postgresql://" + host + ":" + port + "/" + database + "?ApplicationName=myparking-provisioner";
    }

    private static void requireResolved(String property, String value) {
        if (value != null && value.contains("${")) {
            throw new IllegalStateException("myparking.provisioning." + property
                    + " referencia uma variável de ambiente que não está definida");
        }
    }
}
