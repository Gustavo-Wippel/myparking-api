package com.myparking.api.shared.persistence;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Qual restrição do banco foi violada, para a segunda camada das regras de unicidade (ADR 0010):
 * o service consulta antes (o caso comum, com mensagem clara), e quando duas requisições passam
 * juntas por essa consulta, o banco barra a segunda. Aqui se descobre QUAL restrição barrou, para
 * traduzir só as de duplicidade em {@code 409}; qualquer outra é bug e continua virando {@code 500}.
 *
 * <p>Extraído do cadastro de Empresa (plano 001) na T2.1 do plano 002: a Unidade e o Check-in
 * precisam da mesma coisa.
 */
public final class ConstraintViolations {

    private ConstraintViolations() {
    }

    /**
     * O nome da restrição violada (ex.: {@code uk_tenant_slug}, {@code ux_unit_name}), ou
     * {@code null} se a causa não for uma violação de restrição.
     *
     * <p>Por baixo: o Postgres responde com o SQLState {@code 23505} (unique_violation) e o nome da
     * restrição ou do índice na mensagem; o Hibernate o extrai para uma
     * {@link ConstraintViolationException}, e o Spring a embrulha numa
     * {@link DataIntegrityViolationException}. Por isso a busca percorre a cadeia de causas.
     */
    public static String nameOf(DataIntegrityViolationException e) {
        Throwable cause = e;
        while (cause != null) {
            if (cause instanceof ConstraintViolationException violation) {
                return violation.getConstraintName();
            }
            cause = cause.getCause();
        }
        return null;
    }
}
