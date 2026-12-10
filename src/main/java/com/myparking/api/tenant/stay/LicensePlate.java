package com.myparking.api.tenant.stay;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A placa de um veículo (RN-03, D12): um <i>value object</i>. É definida pelo conteúdo, e não por um
 * id; duas placas {@code ABC1234} são iguais (o {@code equals} do record compara o valor).
 *
 * <p>Aceita os dois formatos brasileiros, com ou sem hífen e em qualquer caixa, e guarda a forma
 * normalizada: maiúsculas, sem hífen.
 * <ul>
 *   <li>antigo: 3 letras e 4 números ({@code ABC1234}, {@code abc-1234});</li>
 *   <li>Mercosul: 3 letras, 1 número, 1 letra e 2 números ({@code ABC1D23}).</li>
 * </ul>
 * Os dois diferem só no quinto caractere (número ou letra), então cabem numa expressão só.
 *
 * @param value a placa normalizada, ex.: {@code ABC1D23}
 */
public record LicensePlate(String value) {

    /**
     * Para o {@code @Pattern} do corpo da requisição (T4.2), que responde o {@code 400}: o texto como
     * o cliente digita, com espaços nas pontas, hífen opcional e qualquer caixa. O
     * {@code LicensePlateTest} confere que esta expressão e o {@link #of} aceitam exatamente as mesmas
     * placas.
     */
    public static final String INPUT_REGEX = "\\s*(?i)[A-Z]{3}-?[0-9][A-Z0-9][0-9]{2}\\s*";

    private static final Pattern NORMALIZED = Pattern.compile("[A-Z]{3}[0-9][A-Z0-9][0-9]{2}");

    /** Última defesa: só existe {@code LicensePlate} normalizada. O 400 vem antes, do DTO. */
    public LicensePlate {
        Objects.requireNonNull(value, "placa");
        if (!NORMALIZED.matcher(value).matches()) {
            throw new IllegalArgumentException("Placa fora do formato antigo ou Mercosul: " + value);
        }
    }

    /**
     * A placa como digitada no balcão: {@code " abc-1234 "} vira {@code ABC1234}. {@code Locale.ROOT}
     * para o maiúsculo não depender do idioma do servidor (em turco, "i" viraria "İ").
     */
    public static LicensePlate of(String typed) {
        Objects.requireNonNull(typed, "placa");
        return new LicensePlate(typed.strip().toUpperCase(Locale.ROOT).replaceFirst("^([A-Z]{3})-", "$1"));
    }

    @Override
    public String toString() {
        return value;
    }
}
