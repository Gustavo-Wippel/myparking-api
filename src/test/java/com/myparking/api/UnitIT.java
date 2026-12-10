package com.myparking.api;

import com.myparking.api.platform.TenantConnectionView;
import com.myparking.api.tenancy.TenantRegistry;
import com.myparking.api.tenancy.crypto.CredentialCipher;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import java.sql.Connection;
import java.sql.DriverManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Cadastro e consulta de Unidades na API de verdade (plano 002, T2.1; RF-01, RF-02, RN-15 a RN-17).
 * A migration {@code V2__unit.sql} chega às Empresas pelo provisionamento real.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class UnitIT extends AbstractIntegrationTest {

    private static final String UNIT_A = "unit-a";
    private static final String UNIT_B = "unit-b";

    @Autowired
    private TenantRegistry registry;

    @Autowired
    private CredentialCipher cipher;

    @BeforeAll
    void createTenantsAndOneUnit() {
        createTenant("Unidades A", UNIT_A, "22333444000181");
        createTenant("Unidades B", UNIT_B, "33444555000181");
        assertThat(call(HttpMethod.POST, "/units", UNIT_A, unit("  Centro ", "sc")).status()).isEqualTo(201);
        assertThat(call(HttpMethod.POST, "/units", UNIT_A, unit("Aeroporto", "SC")).status()).isEqualTo(201);
    }

    @Test
    void createsWithLocationNormalizingNameAndState() {
        Reply created = call(HttpMethod.POST, "/units", UNIT_A, unit("Norte", "PR"));

        assertThat(created.status()).isEqualTo(201);
        assertThat(created.body()).contains("\"name\":\"Norte\"", "\"state\":\"PR\"", "\"createdAt\":\"20");
        Reply centro = call(HttpMethod.GET, "/units", UNIT_A, null);
        assertThat(centro.body()).contains("\"name\":\"Centro\"", "\"state\":\"SC\""); // "  Centro " e "sc"
    }

    @Test
    void theSameNameInAnyCaseIsRefusedInTheSameTenant() {
        Reply duplicate = call(HttpMethod.POST, "/units", UNIT_A, unit("CENTRO", "SC"));

        assertThat(duplicate.status()).isEqualTo(409);
        assertThat(duplicate.body()).contains("\"code\":\"UNIT_ALREADY_EXISTS\"");
    }

    @Test
    void theSameNameIsAcceptedInAnotherTenant() {
        assertThat(call(HttpMethod.POST, "/units", UNIT_B, unit("Centro", "SC")).status()).isEqualTo(201);
    }

    @Test
    void listsByNameAndGetsById() {
        Reply list = call(HttpMethod.GET, "/units", UNIT_A, null);
        String firstId = list.body().replaceAll("^\\[\\{\"id\":(\\d+),.*", "$1");

        assertThat(list.status()).isEqualTo(200);
        assertThat(list.body().indexOf("\"Aeroporto\"")).as("ordenado por nome")
                .isNotNegative().isLessThan(list.body().indexOf("\"Centro\""));
        assertThat(call(HttpMethod.GET, "/units/" + firstId, UNIT_A, null).body()).contains("\"name\":\"Aeroporto\"");
    }

    @Test
    void aUnitThatDoesNotExistIs404() {
        Reply missing = call(HttpMethod.GET, "/units/999999", UNIT_A, null);

        assertThat(missing.status()).isEqualTo(404);
        assertThat(missing.body()).contains("\"code\":\"UNIT_NOT_FOUND\"");
    }

    @Test
    void anInvalidStateIs400() {
        Reply invalid = call(HttpMethod.POST, "/units", UNIT_A, unit("Sul", "XX"));

        assertThat(invalid.status()).isEqualTo(400);
        assertThat(invalid.body()).contains("UF deve ser uma das 27 siglas");
    }

    @Test
    void thereIsNoWayToDeleteAUnit() {
        assertThat(call(HttpMethod.DELETE, "/units/1", UNIT_A, null).status()).isEqualTo(405);
    }

    /**
     * A segunda camada, sem a API no caminho: um INSERT direto no banco da Empresa, com o login
     * dela, de um nome que só difere nas maiúsculas. Quem recusa é o índice ux_unit_name.
     */
    @Test
    void theDatabaseItselfRefusesTheSameNameInAnyCase() throws Exception {
        TenantConnectionView a = registry.findConnection(UNIT_A).orElseThrow();
        try (Connection db = DriverManager.getConnection(a.jdbcUrl(), a.dbUsername(),
                cipher.decrypt(a.dbPasswordEncrypted(), a.slug()))) {
            assertThatThrownBy(() -> db.createStatement().executeUpdate("""
                    insert into unit (name, address, city, state, created_at, updated_at)
                    values ('cEnTrO', 'Rua XV, 100', 'Joinville', 'SC', now(), now())"""))
                    .hasMessageContaining("ux_unit_name");
        }
    }

    // Edição (T2.2, RF-03). Cada teste cria a própria Unidade, com nomes que não mudam a ordem
    // conferida em listsByNameAndGetsById ("Aeroporto" continua a primeira).

    @Test
    void editReplacesNameAndAddressAndAcceptsChangingOnlyTheCase() {
        long leste = idOf(call(HttpMethod.POST, "/units", UNIT_A, unit("Leste", "SC")));

        Reply edited = call(HttpMethod.PUT, "/units/" + leste, UNIT_A,
                "{\"name\":\"LESTE\",\"address\":\"Rua 9, 900\",\"city\":\"Blumenau\",\"state\":\"sc\"}");

        assertThat(edited.status()).isEqualTo(200);
        assertThat(edited.body()).contains("\"name\":\"LESTE\"", "\"address\":\"Rua 9, 900\"", "\"city\":\"Blumenau\"");
        assertThat(call(HttpMethod.GET, "/units/" + leste, UNIT_A, null).body()).contains("\"name\":\"LESTE\"");
    }

    @Test
    void editToTheNameOfAnotherUnitIs409AndChangesNothing() {
        long oeste = idOf(call(HttpMethod.POST, "/units", UNIT_A, unit("Oeste", "SC")));

        Reply edited = call(HttpMethod.PUT, "/units/" + oeste, UNIT_A, unit("aeroporto", "SC"));

        assertThat(edited.status()).isEqualTo(409);
        assertThat(edited.body()).contains("\"code\":\"UNIT_ALREADY_EXISTS\"");
        assertThat(call(HttpMethod.GET, "/units/" + oeste, UNIT_A, null).body()).contains("\"name\":\"Oeste\"");
    }

    @Test
    void editOfAUnitThatDoesNotExistIs404() {
        Reply missing = call(HttpMethod.PUT, "/units/999999", UNIT_A, unit("Sul", "SC"));

        assertThat(missing.status()).isEqualTo(404);
        assertThat(missing.body()).contains("\"code\":\"UNIT_NOT_FOUND\"");
    }

    private static long idOf(Reply created) {
        assertThat(created.status()).isEqualTo(201);
        return Long.parseLong(created.body().replaceAll("^\\{\"id\":(\\d+),.*", "$1"));
    }

    private static String unit(String name, String state) {
        return "{\"name\":\"%s\",\"address\":\"Rua XV, 100\",\"city\":\"Joinville\",\"state\":\"%s\"}"
                .formatted(name, state);
    }
}
