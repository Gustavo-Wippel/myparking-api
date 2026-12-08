package com.myparking.api.shared.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * O valor é um CNPJ válido (RN-11), no formato canônico: 14 caracteres, sem pontuação.
 *
 * <ul>
 *   <li>Os 12 primeiros: dígitos ou letras MAIÚSCULAS (o CNPJ alfanumérico existe desde 07/2026);</li>
 *   <li>os 2 últimos: dígitos verificadores, sempre numéricos e conferidos pelo módulo 11.</li>
 * </ul>
 * A API não "conserta" a entrada: máscara ou letras minúsculas são recusadas. Texto vazio ou só
 * com espaços também é recusado (não é um CNPJ).
 *
 * <p>{@code null} é aceito, seguindo a convenção do Bean Validation ({@code @Email}, {@code @Size}...):
 * {@code null} significa "não informado", e quem torna o campo obrigatório é o {@code @NotNull}.
 * Assim o {@code @Cnpj} também serve para um CNPJ opcional, e cada entrada gera uma só mensagem.
 *
 * <p>Uma anotação do Bean Validation é só a "etiqueta": quem faz o trabalho é a classe indicada em
 * {@code validatedBy}, que o Hibernate Validator chama ao validar o objeto.
 */
@Documented
@Constraint(validatedBy = CnpjValidator.class)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface Cnpj {

    String message() default "CNPJ inválido";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
