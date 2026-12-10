package com.myparking.api.platform.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * O DTO inteiro passando pelo Hibernate Validator de verdade, sem subir o Spring: é o mesmo
 * motor que o {@code @Valid} do controller usa, só que chamado diretamente.
 */
class CreateTenantRequestValidationTest {

    private static final String VALID_NAME = "Estacionamento Centro";
    private static final String VALID_SLUG = "centro-sul";
    private static final String VALID_CNPJ = "12ABC34501DE35";

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    @Test
    void validRequestHasNoViolations() {
        assertThat(validate(VALID_NAME, VALID_SLUG, VALID_CNPJ)).isEmpty();
        assertThat(validate(VALID_NAME, "a", "11222333000181")).isEmpty();
        assertThat(validate(VALID_NAME, "x".repeat(45), VALID_CNPJ)).isEmpty(); // no limite
    }

    @ParameterizedTest(name = "slug inválido: \"{0}\"")
    @ValueSource(strings = {
            "Centro",          // maiúscula
            "centro_sul",      // sublinhado (não é aceito: o "_" é reservado para a troca do hífen)
            "estação",         // acento
            "centro;drop",     // ponto e vírgula (SQL)
            "centro sul",      // espaço
            "-centro",         // hífen no começo
            "centro-",         // hífen no fim
            "centro--sul",     // hífens seguidos
            "centro\nsul"      // quebra de linha
    })
    void rejectsInvalidSlug(String slug) {
        assertThat(messagesFor("slug", validate(VALID_NAME, slug, VALID_CNPJ)))
                .anyMatch(message -> message.startsWith("Slug deve ter só letras minúsculas"));
    }

    @Test
    void rejectsSlugLongerThan45() {
        assertThat(messagesFor("slug", validate(VALID_NAME, "x".repeat(46), VALID_CNPJ)))
                .containsExactly("Slug deve ter no máximo 45 caracteres");
    }

    @ParameterizedTest(name = "CNPJ fora do formato canônico: \"{0}\"")
    @ValueSource(strings = {
            "11.222.333/0001-81", // com máscara: o contrato exige sem pontuação
            "12abc34501de35",     // letras minúsculas
            "12ABC34501DEA5",     // letra num dígito verificador
            "1122233300018",      // 13 caracteres
            "112223330001811",    // 15 caracteres
            "11222333 000181"     // espaço
    })
    void rejectsCnpjOutsideCanonicalFormat(String cnpj) {
        assertThat(messagesFor("cnpj", validate(VALID_NAME, VALID_SLUG, cnpj)))
                .singleElement().asString().startsWith("CNPJ deve ter 14 caracteres");
    }

    @Test
    void rejectsCnpjWithWrongCheckDigit() {
        assertThat(messagesFor("cnpj", validate(VALID_NAME, VALID_SLUG, "12ABC34501DE36")))
                .containsExactly("CNPJ com dígito verificador inválido");
    }

    @Test
    void missingFieldsAreRequired() {
        // null = o campo não veio no JSON.
        Set<ConstraintViolation<CreateTenantRequest>> violations = validate(null, null, null);

        assertThat(messagesFor("name", violations)).containsExactly("Nome é obrigatório");
        assertThat(messagesFor("slug", violations)).containsExactly("Slug é obrigatório");
        assertThat(messagesFor("cnpj", violations)).containsExactly("CNPJ é obrigatório");
    }

    @ParameterizedTest(name = "valor vazio \"{0}\" gera exatamente uma mensagem por campo")
    @ValueSource(strings = {"", "   "})
    void emptyValuesAreInvalidWithASingleMessage(String empty) {
        // O campo veio, mas sem conteúdo: é um valor presente e inválido. Uma mensagem por campo,
        // nunca duas (ex.: "obrigatório" + "formato inválido" ao mesmo tempo).
        Set<ConstraintViolation<CreateTenantRequest>> violations = validate(empty, empty, empty);

        assertThat(messagesFor("name", violations)).containsExactly("Nome é obrigatório");
        assertThat(messagesFor("slug", violations)).singleElement().asString()
                .startsWith("Slug deve ter só letras minúsculas");
        assertThat(messagesFor("cnpj", violations)).singleElement().asString()
                .startsWith("CNPJ deve ter 14 caracteres");
    }

    private static Set<ConstraintViolation<CreateTenantRequest>> validate(String name, String slug, String cnpj) {
        return validator.validate(new CreateTenantRequest(name, slug, cnpj));
    }

    private static Set<String> messagesFor(String field, Set<ConstraintViolation<CreateTenantRequest>> violations) {
        return violations.stream()
                .filter(v -> v.getPropertyPath().toString().equals(field))
                .map(ConstraintViolation::getMessage)
                .collect(Collectors.toSet());
    }
}
