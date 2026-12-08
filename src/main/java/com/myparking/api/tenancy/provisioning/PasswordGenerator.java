package com.myparking.api.tenancy.provisioning;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;

/**
 * Gera a senha do login do banco de cada Empresa (decisão da T2.4a).
 *
 * <p>32 caracteres de {@code [A-Za-z0-9]}: log2(62) × 32 ≈ 190 bits de aleatoriedade (128 já é
 * considerado inquebrável por força bruta). Só letras e números porque a senha vai DENTRO de um
 * comando DDL ({@code CREATE ROLE ... PASSWORD '...'}), que não aceita parâmetro {@code ?}: sem
 * aspas, barras ou ponto e vírgula possíveis, o literal SQL não tem como ser "quebrado".
 *
 * <p>{@link SecureRandom}, e nunca {@code java.util.Random}: o Random é previsível (com algumas
 * saídas, dá para calcular as próximas). {@code nextInt(62)} sorteia sem viés; um
 * {@code byte % 62} favoreceria os primeiros caracteres do alfabeto ("modulo bias").
 */
@Component
public class PasswordGenerator {

    static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    static final int LENGTH = 32;

    private final SecureRandom random = new SecureRandom();

    public String generate() {
        StringBuilder password = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) {
            password.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return password.toString();
    }
}
