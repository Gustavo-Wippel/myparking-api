package com.myparking.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * O 409 da Empresa duplicada diz qual campo bateu (plano 004): o front mostra o erro embaixo do Slug ou do
 * CNPJ, como nos 400 de validação. Os slugs e os CNPJs daqui são únicos entre as suítes, que dividem os containers.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TenantDuplicateIT extends AbstractIntegrationTest {

    private static final String CNPJ = "71671718000158";

    @BeforeAll
    void createTheOriginal() {
        createTenant("Duplicável Original", "duplicavel-original", CNPJ);
    }

    @Test
    void aRepeatedSlugPointsToTheSlugField() {
        Reply reply = create("duplicavel-original", "72872930000146");

        assertThat(reply.status()).isEqualTo(409);
        assertThat(reply.body())
                .contains("\"code\":\"TENANT_ALREADY_EXISTS\"")
                .contains("\"errors\":[{\"field\":\"slug\",\"message\":\"Já existe uma Empresa com este slug.\"}]");
    }

    @Test
    void aRepeatedCnpjPointsToTheCnpjField() {
        Reply reply = create("duplicavel-outra", CNPJ);

        assertThat(reply.status()).isEqualTo(409);
        assertThat(reply.body())
                .contains("\"code\":\"TENANT_ALREADY_EXISTS\"")
                .contains("\"errors\":[{\"field\":\"cnpj\",\"message\":\"Já existe uma Empresa com este CNPJ.\"}]")
                .as("o CNPJ digitado não volta na resposta: só o nome do campo").doesNotContain(CNPJ);
    }

    private Reply create(String slug, String cnpj) {
        return call(HttpMethod.POST, "/platform/tenants", null,
                "{\"name\":\"Duplicável\",\"slug\":\"%s\",\"cnpj\":\"%s\"}".formatted(slug, cnpj));
    }
}
