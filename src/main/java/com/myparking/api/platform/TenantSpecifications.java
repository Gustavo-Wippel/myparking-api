package com.myparking.api.platform;

import org.springframework.data.jpa.domain.Specification;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Os filtros da lista de Empresas (plano 004, T1.4), como {@link Specification}: cada filtro é um pedaço de
 * {@code where} montado pela Criteria API, e o serviço junta só os que vieram. É o jeito do Spring Data para
 * filtros opcionais, sem uma consulta para cada combinação (status, busca, os dois, nenhum).
 *
 * <p>O termo nunca entra no texto do SQL: a Criteria API o manda como parâmetro ({@code like ?}), e o banco o trata
 * como dado. É isso que impede o SQL injection, e não o escape abaixo.
 */
final class TenantSpecifications {

    /** O tamanho máximo da busca (análise 004, D13), conferido no controller. */
    static final int MAX_QUERY_LENGTH = 100;

    /** O escape do LIKE. O PostgreSQL já usa a barra invertida por padrão; aqui ela fica explícita. */
    private static final char ESCAPE = '\\';

    /** A pontuação de um CNPJ digitado ("12.ABC.345/01DE-35") e espaços. */
    private static final Pattern CNPJ_PUNCTUATION = Pattern.compile("[.\\-/\\s]");
    private static final Pattern CNPJ_CHARACTERS = Pattern.compile("^[0-9A-Z]+$");
    private static final Pattern HAS_DIGIT = Pattern.compile("\\d");

    private TenantSpecifications() {
    }

    static Specification<Tenant> hasStatus(TenantStatus status) {
        return (root, query, cb) -> cb.equal(root.get("status"), status);
    }

    /**
     * O termo no nome ou no slug, sem diferenciar maiúsculas. Se ele tiver um número, também no CNPJ, sem a
     * pontuação: "11.222.333" acha "11222333000181". Sem número, o CNPJ fica de fora, para "demo" não ser
     * comparado com CNPJs alfanuméricos.
     *
     * @param term já sem espaços nas pontas e não vazio
     */
    static Specification<Tenant> matches(String term) {
        String lower = term.toLowerCase(Locale.ROOT);
        String cnpj = CNPJ_PUNCTUATION.matcher(term).replaceAll("").toUpperCase(Locale.ROOT);
        boolean searchCnpj = HAS_DIGIT.matcher(cnpj).find() && CNPJ_CHARACTERS.matcher(cnpj).matches();
        return (root, query, cb) -> {
            var byName = cb.like(cb.lower(root.get("name")), contains(lower), ESCAPE);
            var bySlug = cb.like(root.get("slug"), contains(lower), ESCAPE);
            return searchCnpj
                    ? cb.or(byName, bySlug, cb.like(root.get("cnpj"), contains(cnpj), ESCAPE))
                    : cb.or(byName, bySlug);
        };
    }

    /**
     * "Contém": o termo entre {@code %}. Antes, o {@code %} e o {@code _} digitados viram texto literal; sem isso,
     * uma busca por "%" traria todas as Empresas e "_" acharia qualquer caractere. A barra invertida vem primeiro,
     * senão ela escaparia as barras que o próprio método acrescenta.
     */
    static String contains(String term) {
        String escaped = term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }
}
