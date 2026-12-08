package com.myparking.api.shared.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

import java.util.regex.Pattern;

/**
 * Validação do {@link Cnpj}: formato canônico + dígitos verificadores (módulo 11).
 *
 * <p>Cálculo (regra da Receita, que vale para o CNPJ numérico e para o alfanumérico):
 * <ol>
 *   <li>cada caractere vale o seu código ASCII − 48. Dígitos mantêm o valor ('0' = 0 ... '9' = 9);
 *       letras começam em 17 ('A' = 65 − 48 = 17 ... 'Z' = 42);</li>
 *   <li>multiplica-se cada valor por um peso que, da DIREITA para a esquerda, vai de 2 a 9 e
 *       recomeça em 2;</li>
 *   <li>resto = soma % 11; dígito = 0 se o resto for 0 ou 1; senão, 11 − resto;</li>
 *   <li>o 1º dígito usa os 12 primeiros caracteres; o 2º usa os 12 + o 1º dígito.</li>
 * </ol>
 */
public class CnpjValidator implements ConstraintValidator<Cnpj, String> {

    private static final Pattern CANONICAL = Pattern.compile("^[0-9A-Z]{12}[0-9]{2}$");

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null) {
            // null = "não informado": quem exige presença é o @NotNull (convenção do Bean Validation).
            // Vazio e espaços NÃO entram aqui: são valores presentes e inválidos, e caem no formato.
            return true;
        }
        if (!CANONICAL.matcher(value).matches()) {
            replaceMessage(context, "CNPJ deve ter 14 caracteres, sem pontuação: letras maiúsculas e "
                    + "números, com os 2 últimos numéricos (ex.: 12ABC34501DE35)");
            return false;
        }
        if (!hasValidCheckDigits(value)) {
            replaceMessage(context, "CNPJ com dígito verificador inválido");
            return false;
        }
        return true;
    }

    /** O algoritmo puro, sem Bean Validation: recebe um CNPJ já no formato canônico. */
    static boolean hasValidCheckDigits(String cnpj) {
        if (cnpj.chars().distinct().count() == 1) {
            return false; // 00000000000000, 11111111111111...: passam no cálculo, mas não existem
        }
        int first = checkDigit(cnpj, 12);
        int second = checkDigit(cnpj, 13);
        return cnpj.charAt(12) - '0' == first && cnpj.charAt(13) - '0' == second;
    }

    private static int checkDigit(String cnpj, int length) {
        int sum = 0;
        int weight = 2;
        for (int i = length - 1; i >= 0; i--) {
            sum += (cnpj.charAt(i) - '0') * weight; // ASCII − 48
            weight = (weight == 9) ? 2 : weight + 1;
        }
        int remainder = sum % 11;
        return remainder < 2 ? 0 : 11 - remainder;
    }

    /** Troca a mensagem padrão ("CNPJ inválido") por uma que diz exatamente o que está errado. */
    private static void replaceMessage(ConstraintValidatorContext context, String message) {
        context.disableDefaultConstraintViolation();
        context.buildConstraintViolationWithTemplate(message).addConstraintViolation();
    }
}
