package com.myparking.api.shared.logging;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * Liga o appender OTEL do {@code logback-spring.xml} ao {@link OpenTelemetry} da API (plano 006, T2.1).
 *
 * <p>O Logback cria o appender antes do Spring, então o appender não tem como receber o bean por injeção:
 * até aqui, ele guarda as linhas num buffer. O {@link OpenTelemetryAppender#install} procura os appenders do
 * tipo no Logback, entrega o {@link OpenTelemetry} a cada um e despeja o buffer. É o caminho da documentação
 * do Spring Boot (Actuator, Loggers, OpenTelemetry).
 *
 * <p>Com o envio desligado ({@code management.logging.export.otlp.enabled=false}, o padrão fora do dev), o
 * {@link OpenTelemetry} do Boot não tem exportador de logs, e as linhas morrem ali.
 */
@Component
class OpenTelemetryAppenderInstaller implements InitializingBean {

    private final OpenTelemetry openTelemetry;

    OpenTelemetryAppenderInstaller(OpenTelemetry openTelemetry) {
        this.openTelemetry = openTelemetry;
    }

    @Override
    public void afterPropertiesSet() {
        OpenTelemetryAppender.install(openTelemetry);
    }
}
