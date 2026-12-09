package com.myparking.api.platform;

/**
 * Projeção com o necessário para abrir o pool de uma Empresa (T3.3): onde fica o banco e com qual
 * login entrar. Lida uma vez por Empresa, quando o pool é criado, e não a cada requisição. A senha
 * vem cifrada; só o {@code TenantDataSourceFactory} a decifra, na hora de montar o pool.
 */
public record TenantConnectionView(
        String slug,
        String dbHost,
        int dbPort,
        String dbName,
        String dbUsername,
        byte[] dbPasswordEncrypted) {
}
