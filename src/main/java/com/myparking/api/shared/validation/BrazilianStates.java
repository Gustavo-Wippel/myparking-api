package com.myparking.api.shared.validation;

/** As 27 siglas de UF (26 estados e o DF), para validar endereços (análise 002, RN-17). */
public final class BrazilianStates {

    /**
     * Uma das 27 siglas, em maiúsculas ou minúsculas ({@code (?i)}): a API aceita "sc" e grava "SC".
     * A migration {@code V2__unit.sql} tem a mesma lista, como última linha de defesa.
     */
    public static final String REGEX = "(?i)AC|AL|AP|AM|BA|CE|DF|ES|GO|MA|MT|MS|MG|PA|PB|PR|PE|PI|RJ|RN|RS|RO|RR|SC|SP|SE|TO";

    private BrazilianStates() {
    }
}
