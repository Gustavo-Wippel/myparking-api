package com.myparking.api.tenancy.provisioning;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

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
 * @param staleAfter    há quanto tempo uma Empresa precisa estar em PROVISIONING para ser
 *                      considerada interrompida e aceita pelo reprocessamento (T2.6). Precisa ser bem
 *                      maior que o provisionamento mais demorado possível: veja
 *                      {@link #MIN_STALE_AFTER} e os limites de tempo em {@link #jdbcUrl}.
 */
@Validated
@ConfigurationProperties("myparking.provisioning")
public record ProvisioningProperties(
        @NotBlank String host,
        @Min(1) @Max(65535) int port,
        @NotBlank String adminDatabase,
        @NotBlank String username,
        @NotBlank String password,
        @NotNull Duration staleAfter) {

    /** Segundos para abrir a conexão TCP com o servidor das Empresas (connectTimeout do driver). */
    static final int CONNECT_TIMEOUT_SECONDS = 10;

    /**
     * Segundos esperando a resposta de UM comando (socketTimeout do driver). O padrão do driver é 0,
     * ou seja, esperar para sempre: um servidor que parou de responder travaria o provisionamento
     * indefinidamente, e nenhum intervalo de "interrompido" seria seguro.
     */
    static final int SOCKET_TIMEOUT_SECONDS = 60;

    /**
     * Piso do {@code staleAfter}. Um provisionamento normal leva segundos; com os limites acima, um
     * travado termina em erro em pouco mais de um minuto por comando. Abaixo disso, a API correria o
     * risco de marcar como interrompido um provisionamento ainda em andamento noutra instância.
     */
    static final Duration MIN_STALE_AFTER = Duration.ofMinutes(5);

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
        if (staleAfter != null && staleAfter.compareTo(MIN_STALE_AFTER) < 0) {
            throw new IllegalStateException("myparking.provisioning.stale-after precisa ser de pelo menos "
                    + MIN_STALE_AFTER.toMinutes() + " minutos");
        }
    }

    /**
     * URL JDBC de um banco deste servidor, usada pelo provisionador e pelo Flyway das Empresas. O
     * ApplicationName aparece na pg_stat_activity; os timeouts limitam quanto um provisionamento
     * pode durar. O logServerErrorDetail=false tira o "Detail" do Postgres das exceções (plano 006, T2.3):
     * o nome da restrição fica, o dado que a violou não.
     */
    public String jdbcUrl(String database) {
        return "jdbc:postgresql://" + host + ":" + port + "/" + database
                + "?ApplicationName=myparking-provisioner"
                + "&connectTimeout=" + CONNECT_TIMEOUT_SECONDS
                + "&socketTimeout=" + SOCKET_TIMEOUT_SECONDS
                + "&logServerErrorDetail=false";
    }

    private static void requireResolved(String property, String value) {
        if (value != null && value.contains("${")) {
            throw new IllegalStateException("myparking.provisioning." + property
                    + " referencia uma variável de ambiente que não está definida");
        }
    }
}
