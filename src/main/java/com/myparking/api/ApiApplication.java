package com.myparking.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.time.ZoneOffset;
import java.util.TimeZone;

@SpringBootApplication
public class ApiApplication {

    public static void main(String[] args) {
        // O servidor trabalha sempre em UTC (análise 002, D23), seja qual for o fuso da máquina.
        // Tem de vir antes do run: logs, JDBC e Hibernate leem o fuso padrão ao iniciar.
        // Os testes não passam por aqui: o pom.xml passa -Duser.timezone=UTC para eles.
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.UTC));
        SpringApplication.run(ApiApplication.class, args);
    }
}
