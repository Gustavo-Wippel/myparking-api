package com.myparking.api.platform;

/**
 * Projeção com o necessário para abrir o pool de uma Empresa (T3.3) ou migrar o banco dela (T3.4):
 * onde fica o banco e com qual
 * login entrar. Lida uma vez por Empresa, e não a cada requisição. A senha
 * vem cifrada; só é decifrada na hora de conectar.
 */
public record TenantConnectionView(
        String slug,
        String dbHost,
        int dbPort,
        String dbName,
        String dbUsername,
        byte[] dbPasswordEncrypted) {

    /** O endereço JDBC do banco da Empresa, sem parâmetros (cada uso acrescenta os seus). */
    public String jdbcUrl() {
        return "jdbc:postgresql://" + dbHost + ":" + dbPort + "/" + dbName;
    }
}
