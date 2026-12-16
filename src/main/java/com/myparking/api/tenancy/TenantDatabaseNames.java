package com.myparking.api.tenancy;

import java.util.regex.Pattern;

/**
 * Nomes, no PostgreSQL, do banco e dos dois papéis de uma Empresa, derivados do slug (ADR 0003, ADR 0021).
 *
 * <pre>
 * slug "centro-sul"  →  banco         parking_centro_sul
 *                    →  dono          parking_centro_sul_owner  (NOLOGIN: dono do banco e das tabelas)
 *                    →  aplicação     parking_centro_sul_app    (LOGIN: só lê e grava dados; o pool usa este)
 * </pre>
 *
 * <p>Os papéis são objetos do SERVIDOR (valem para todos os bancos), não do banco: por isso precisam
 * de um nome único por Empresa. Nada disso cria tabelas dentro do banco da Empresa.
 *
 * <p>Esses nomes vão ser CONCATENADOS em comandos SQL de DDL ({@code CREATE DATABASE ...}), que
 * não aceitam parâmetros ({@code ?}). A defesa contra SQL injection é a lista permitida: todo nome
 * é conferido com {@link #IDENTIFIER} na construção, então um objeto desta classe nunca carrega um
 * nome perigoso, venha ele de um slug novo ou do cadastro no banco.
 */
public record TenantDatabaseNames(String databaseName, String ownerRole, String appLogin) {

    /** O slug que o cadastro aceita: minúsculas sem acento e números, com hífens só entre eles. */
    public static final String SLUG_REGEX = "^[a-z0-9]+(-[a-z0-9]+)*$";

    /**
     * O maior sufixo é {@code _owner} (6): 45 + 6 = 51, o máximo de {@link #IDENTIFIER} depois do
     * prefixo. O nome mais longo fica com 59 caracteres, abaixo do limite de 63 do PostgreSQL
     * ({@code NAMEDATALEN}); acima dele, o Postgres CORTA o nome em silêncio, e dois slugs longos
     * poderiam virar o mesmo papel.
     */
    public static final int MAX_SLUG_LENGTH = 45;

    private static final String PREFIX = "parking_";
    private static final String OWNER_SUFFIX = "_owner";
    private static final String APP_SUFFIX = "_app";
    private static final Pattern SLUG = Pattern.compile(SLUG_REGEX);
    private static final Pattern IDENTIFIER = Pattern.compile("^parking_[a-z0-9_]{1,51}$");

    /** Construtor compacto: roda em TODA criação, inclusive a partir de valores lidos do banco. */
    public TenantDatabaseNames {
        requireSafeIdentifier(databaseName, "banco");
        requireSafeIdentifier(ownerRole, "papel dono");
        requireSafeIdentifier(appLogin, "login da aplicação");
    }

    /**
     * Se o texto tem o formato de um slug (o mesmo do cadastro). O tamanho é conferido antes da
     * regex, para um valor enorme vindo de um header nem chegar a ela.
     */
    public static boolean isValidSlug(String slug) {
        return slug != null && slug.length() <= MAX_SLUG_LENGTH && SLUG.matcher(slug).matches();
    }

    /** Deriva os nomes a partir de um slug; recusa um slug fora do padrão. */
    public static TenantDatabaseNames fromSlug(String slug) {
        if (!isValidSlug(slug)) {
            // O valor recebido NÃO entra na mensagem: pode conter quebras de linha ou SQL.
            throw new IllegalArgumentException("Slug fora do padrão; não é possível derivar os nomes do banco");
        }
        // Sem ambiguidade: o slug não aceita "_", então "centro-sul" é o único que vira "centro_sul".
        String base = PREFIX + slug.replace('-', '_');
        return new TenantDatabaseNames(base, base + OWNER_SUFFIX, base + APP_SUFFIX);
    }

    /**
     * Confere um nome lido do cadastro (ex.: o login da aplicação) antes de concatená-lo num comando, e o
     * devolve. É a mesma lista permitida dos nomes derivados do slug.
     */
    public static String requireSafeRoleName(String name) {
        requireSafeIdentifier(name, "papel");
        return name;
    }

    private static void requireSafeIdentifier(String name, String kind) {
        if (name == null || !IDENTIFIER.matcher(name).matches()) {
            throw new IllegalArgumentException("Nome de " + kind + " fora do padrão ^parking_[a-z0-9_]{1,51}$");
        }
    }
}
