package com.myparking.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpMethod;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A busca da lista de Empresas (plano 004, T1.4; análise 004, D13). Os containers são os mesmos de todas as
 * suítes, então a lista tem as Empresas dos outros testes: aqui, os termos ("Buscável") e os CNPJs são únicos.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TenantSearchIT extends AbstractIntegrationTest {

    @BeforeAll
    void createTheTenants() {
        createTenant("Buscável Alfa Park", "buscavel-alfa", "61661661000152");
        createTenant("BUSCÁVEL Beta Garagem", "buscavel-beta", "62662662000184");
        createTenant("Estacionamento Gama", "buscavel-gama", "BUSC4X12000116");
        String beta = tenantIdOf("buscavel-beta");
        assertThat(call(HttpMethod.POST, "/platform/tenants/" + beta + "/suspend", null,
                "{\"reason\":\"Teste da busca\"}").status()).isEqualTo(200);
    }

    @Test
    void theTermIsFoundInTheNameIgnoringCase() {
        assertThat(slugsFor("q=buscável")).containsExactlyInAnyOrder("buscavel-alfa", "buscavel-beta");
        assertThat(slugsFor("q=BUSCÁVEL")).containsExactlyInAnyOrder("buscavel-alfa", "buscavel-beta");
        assertThat(slugsFor("q=alfa park")).containsExactly("buscavel-alfa");
    }

    @Test
    void theTermIsFoundInTheSlug() {
        assertThat(slugsFor("q=buscavel-")).containsExactlyInAnyOrder("buscavel-alfa", "buscavel-beta", "buscavel-gama");
    }

    @Test
    void aPieceOfTheCnpjIsFoundWithOrWithoutPunctuation() {
        assertThat(slugsFor("q=61.661.661")).containsExactly("buscavel-alfa");
        assertThat(slugsFor("q=626626620001")).containsExactly("buscavel-beta");
        assertThat(slugsFor("q=busc4x.12")).as("o CNPJ alfanumérico, digitado em minúsculas")
                .containsExactly("buscavel-gama");
    }

    @Test
    void theWildcardsTypedAreLiteralText() {
        Reply percent = list("q=%");
        Reply underscore = list("q=_");

        assertThat(percent.status()).isEqualTo(200);
        assertThat(totalOf(percent)).as("%% não traz todas").isZero();
        assertThat(totalOf(underscore)).as("_ não é qualquer caractere").isZero();
    }

    @Test
    void theSearchCombinesWithTheStatusFilterAndThePagination() {
        assertThat(slugsFor("q=buscável&status=SUSPENDED")).containsExactly("buscavel-beta");
        assertThat(slugsFor("q=buscável&status=ACTIVE")).containsExactly("buscavel-alfa");

        Reply firstPage = list("q=buscavel-&size=2&sort=slug,asc");
        Reply secondPage = list("q=buscavel-&size=2&page=1&sort=slug,asc");
        assertThat(slugsOf(firstPage)).containsExactly("buscavel-alfa", "buscavel-beta");
        assertThat(slugsOf(secondPage)).containsExactly("buscavel-gama");
        assertThat(totalOf(firstPage)).as("o total conta com o mesmo filtro").isEqualTo(3);
    }

    @Test
    void aBlankTermMeansNoSearch() {
        assertThat(totalOf(list("q=   "))).isEqualTo(totalOf(list("")));
    }

    @Test
    void aTermLongerThan100CharactersIsA400WithTheField() {
        Reply reply = list("q=" + "a".repeat(101));

        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.body()).contains("\"code\":\"VALIDATION_ERROR\"", "\"field\":\"q\"",
                "Busca deve ter no máximo 100 caracteres", "\"requestId\":\"");
        assertThat(list("q=" + "a".repeat(100)).status()).isEqualTo(200);
    }

    /**
     * O plano usa o índice trigram quando a tabela é grande. Com poucas linhas, o planner prefere ler a tabela
     * (é mais barato), então o teste desliga o seq scan só nesta conexão: a pergunta é se o índice SERVE para a
     * consulta, não se ele compensa com três linhas.
     */
    @Test
    void theSearchCanUseTheTrigramIndexes() throws SQLException {
        List<String> plan = new ArrayList<>();
        try (Connection auth = authDatabase(); Statement sql = auth.createStatement()) {
            sql.execute("set enable_seqscan = off");
            try (ResultSet rows = sql.executeQuery("explain select id from tenant where lower(name) like '%alfa%' "
                    + "or slug like '%alfa%' or cnpj like '%6166%'")) {
                while (rows.next()) {
                    plan.add(rows.getString(1));
                }
            }
        }
        assertThat(String.join("\n", plan)).contains("ix_tenant_name_trgm", "ix_tenant_slug_trgm", "ix_tenant_cnpj_trgm");
    }

    /**
     * O termo vai cru: o RestClient codifica a URL (o {@code %} vira {@code %25}, o {@code á} vira {@code %C3%A1}).
     * Codificar aqui também faria a API receber o texto já codificado.
     */
    private Reply list(String query) {
        // size=100 por padrão, para as Empresas dos outros testes não empurrarem as daqui para outra página.
        String size = query.contains("size=") ? "" : "size=100&";
        return call(HttpMethod.GET, "/platform/tenants?" + size + query, null, null);
    }

    private List<String> slugsFor(String query) {
        Reply reply = list(query);
        assertThat(reply.status()).as(query).isEqualTo(200);
        return slugsOf(reply).stream().filter(slug -> slug.startsWith("buscavel-")).toList();
    }

    private static List<String> slugsOf(Reply reply) {
        List<String> slugs = new ArrayList<>();
        Matcher slug = Pattern.compile("\"slug\":\"([^\"]+)\"").matcher(reply.body());
        while (slug.find()) {
            slugs.add(slug.group(1));
        }
        return slugs;
    }

    private static long totalOf(Reply reply) {
        Matcher total = Pattern.compile("\"totalElements\":(\\d+)").matcher(reply.body());
        assertThat(total.find()).as(reply.body()).isTrue();
        return Long.parseLong(total.group(1));
    }
}
