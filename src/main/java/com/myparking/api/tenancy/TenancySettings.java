package com.myparking.api.tenancy;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * As conexões com os bancos das Empresas ({@code myparking.tenancy.*}, ADR 0022).
 *
 * <p><b>Três limites, em três lugares</b> (análise 005, seção 6):
 * <ul>
 *   <li>o pool, de {@value #POOL_SIZE} conexões, é de UMA instância da API;</li>
 *   <li>o {@code CONNECTION LIMIT} do login da aplicação é do SERVIDOR: soma todas as instâncias;</li>
 *   <li>o {@code max_connections} é do servidor inteiro, somando todas as Empresas.</li>
 * </ul>
 * Com N instâncias, o login precisa aceitar {@code N × pool} mais uma folga ({@value #HEADROOM}: o Flyway
 * e um {@code psql} de emergência). Antes do ADR 0022 o limite era 10, fixo: com 2 instâncias a folga
 * sumia, e com 3 a terceira recebia {@code too many connections for role}.
 *
 * @param instances      quantas instâncias da API podem rodar ao mesmo tempo (no dev, 1)
 * @param poolIdleExpiry quanto tempo sem uso até o pool de uma Empresa ser fechado e sair da memória;
 *                       precisa ser maior que o {@link #CONNECTION_IDLE_TIMEOUT}, para que o pool, quando
 *                       despejado, normalmente já não tenha nenhuma conexão aberta
 */
@Validated
@ConfigurationProperties("myparking.tenancy")
public record TenancySettings(
        @DefaultValue("1") @Min(1) @Max(50) int instances,
        @DefaultValue("10m") @NotNull Duration poolIdleExpiry) {

    /** Conexões no pool de UMA instância, por Empresa (T3.3 do plano 001). */
    public static final int POOL_SIZE = 5;

    /** Conexões além das instâncias: o Flyway e um {@code psql} de emergência. */
    public static final int HEADROOM = 2;

    /** Uma conexão parada há mais que isto é fechada pelo Hikari (T3.3 do plano 001). */
    public static final Duration CONNECTION_IDLE_TIMEOUT = Duration.ofMinutes(2);

    public TenancySettings {
        if (poolIdleExpiry != null && poolIdleExpiry.compareTo(CONNECTION_IDLE_TIMEOUT) <= 0) {
            throw new IllegalStateException("myparking.tenancy.pool-idle-expiry precisa ser maior que "
                    + CONNECTION_IDLE_TIMEOUT.toMinutes() + " minutos (o fechamento das conexões paradas)");
        }
    }

    /** O {@code CONNECTION LIMIT} do login da aplicação de cada Empresa: {@code N × pool + folga}. */
    public int connectionLimit() {
        return instances * POOL_SIZE + HEADROOM;
    }
}
