package com.myparking.api.tenancy.routing;

import com.zaxxer.hikari.HikariDataSource;

import javax.sql.DataSource;

/**
 * O pool de uma Empresa em duas faces (plano 006, T3.1; ADR 0026).
 *
 * @param hikari      o pool de verdade: o roteador o usa para contar as conexões em uso e para fechá-lo no
 *                    despejo do cache (ADR 0022);
 * @param connections o mesmo pool com o proxy de observação na frente: é dele que saem as conexões, e cada
 *                    consulta vira um span com {@code jdbc.datasource.name = tenant-<slug>}.
 */
public record TenantPool(HikariDataSource hikari, DataSource connections) implements AutoCloseable {

    @Override
    public void close() {
        hikari.close();
    }
}
