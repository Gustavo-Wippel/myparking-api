package com.myparking.api.tenancy;

import java.util.regex.Pattern;

/**
 * Nomes, no PostgreSQL, do banco e do login de uma Empresa, derivados do slug (ADR 0003).
 *
 * <pre>
 * slug "centro-sul"  →  banco  parking_centro_sul
 *                    →  login  parking_centro_sul_user
 * </pre>
 *
 * <p>O login é um objeto do SERVIDOR (vale para todos os bancos), não do banco: por isso precisa
 * de um nome único por Empresa. Nada disso cria tabelas dentro do banco da Empresa.
 *
 * <p>Esses nomes vão ser CONCATENADOS em comandos SQL de DDL ({@code CREATE DATABASE ...}), que
 * não aceitam parâmetros ({@code ?}). A defesa contra SQL injection é a lista permitida: todo nome
 * é conferido com {@link #IDENTIFIER} na construção, então um objeto desta classe nunca carrega um
 * nome perigoso, venha ele de um slug novo ou do cadastro no banco.
 */
public record TenantDatabaseNames(String databaseName, String username) {

    /** O slug que o cadastro aceita: minúsculas sem acento e números, com hífens só entre eles. */
    public static final String SLUG_REGEX = "^[a-z0-9]+(-[a-z0-9]+)*$";

    /**
     * {@code parking_<slug>_user} precisa caber em {@code ^parking_[a-z0-9_]{1,50}$}:
     * 50 − 5 ({@code _user}) = 45. Também deixa os nomes abaixo do limite de 63 do PostgreSQL.
     */
    public static final int MAX_SLUG_LENGTH = 45;

    private static final String PREFIX = "parking_";
    private static final String USER_SUFFIX = "_user";
    private static final Pattern SLUG = Pattern.compile(SLUG_REGEX);
    private static final Pattern IDENTIFIER = Pattern.compile("^parking_[a-z0-9_]{1,50}$");

    /** Construtor compacto: roda em TODA criação, inclusive a partir de valores lidos do banco. */
    public TenantDatabaseNames {
        requireSafeIdentifier(databaseName, "banco");
        requireSafeIdentifier(username, "login");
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
        return new TenantDatabaseNames(base, base + USER_SUFFIX);
    }

    private static void requireSafeIdentifier(String name, String kind) {
        if (name == null || !IDENTIFIER.matcher(name).matches()) {
            throw new IllegalArgumentException("Nome de " + kind + " fora do padrão ^parking_[a-z0-9_]{1,50}$");
        }
    }
}
