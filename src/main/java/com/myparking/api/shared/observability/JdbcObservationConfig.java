package com.myparking.api.shared.observability;

import io.micrometer.tracing.Tracer;
import net.ttddyy.observation.tracing.ConnectionTracingObservationHandler;
import net.ttddyy.observation.tracing.HikariJdbcObservationFilter;
import net.ttddyy.observation.tracing.QueryTracingObservationHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

/**
 * Os handlers que transformam as observações do {@link JdbcObservation} em spans (plano 006, T3.1).
 *
 * <p>O Spring Boot junta os handlers de tracing num grupo e usa o primeiro que aceitar cada observação, na ordem
 * dos beans. O handler genérico dele tem a ordem {@code 2147482647}, e os de envio e recebimento, 1000 e 2000.
 * Com {@code @Order(0)}, os de JDBC vêm antes: a conexão vira um span do tipo cliente, com o nome do banco,
 * e a consulta vira um span com o texto dela. Os valores de ordem do Boot foram conferidos no jar do 4.0.8
 * ({@code MicrometerTracingAutoConfiguration}).
 */
@Configuration(proxyBeanMethods = false)
class JdbcObservationConfig {

    @Bean
    @Order(0)
    ConnectionTracingObservationHandler connectionTracingObservationHandler(Tracer tracer) {
        return new ConnectionTracingObservationHandler(tracer);
    }

    @Bean
    @Order(0)
    QueryTracingObservationHandler queryTracingObservationHandler(Tracer tracer) {
        return new QueryTracingObservationHandler(tracer);
    }

    /** Põe o nome do pool do Hikari ({@code jdbc.datasource.pool}) na observação da conexão. */
    @Bean
    HikariJdbcObservationFilter hikariJdbcObservationFilter() {
        return new HikariJdbcObservationFilter();
    }
}
