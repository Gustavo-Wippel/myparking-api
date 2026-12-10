package com.myparking.api.shared.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneOffset;

/**
 * O relógio da aplicação (análise 002, T1.1). Todo código novo que precisa de "agora" recebe este
 * {@link Clock} injetado, em vez de chamar {@code Instant.now()}: nos testes, ele vira um relógio
 * fixo ou controlado à mão, e os limites do cálculo (ex.: 15min01s) ficam testáveis.
 *
 * <p>{@code tickSeconds}: o relógio só "anda" de segundo em segundo, então todo horário sai sem
 * frações (D28). O Java guarda nanossegundos e o {@code timestamptz} do Postgres, microssegundos;
 * truncando a segundos, a memória e o banco têm sempre o mesmo valor, e um limite como "15min00s"
 * não muda de lado ao ser gravado.
 *
 * <p>O código do plano 001 ({@code @CreationTimestamp} e {@code @UpdateTimestamp} da Empresa e o
 * reprocessamento) continua com o relógio do Hibernate e da JVM: já é absoluto, e mudá-lo não
 * mudaria o comportamento (decisão da T1.1).
 */
@Configuration(proxyBeanMethods = false)
public class ClockConfig {

    @Bean
    Clock clock() {
        return Clock.tickSeconds(ZoneOffset.UTC);
    }
}
