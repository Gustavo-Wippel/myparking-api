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
import java.sql.ResultSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A prova de isolamento entre Empresas (plano 001 T6.1, RN-05, RN-08): duas Empresas criadas pelo
 * {@code POST /platform/tenants} real (banco, login, migrations e senha cifrada, como em produção),
 * sobre a infraestrutura de {@link AbstractIntegrationTest}.
 *
 * <p>Com o Tomcat de uma thread só (configurado na base), toda requisição roda na MESMA thread: se o
 * {@code TenantContext} não for limpo, a requisição seguinte o herda, e o teste 2 falha.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TenantIsolationIT extends AbstractIntegrationTest {

    @Autowired
    private TenantRegistry registry;

    @Autowired
    private CredentialCipher cipher;

    @BeforeAll
    void createTwoTenantsThroughTheRealFlow() {
        createTenant("Isolamento A", "iso-a", "11222333000181");
        createTenant("Isolamento B", "iso-b", "11222333009138");
    }

    @Test
    void eachTenantReadsOnlyItsOwnDatabase() {
        // Alternando, na mesma thread: o slug vem da tenant_metadata, lida DENTRO do banco de cada uma.
        for (int i = 0; i < 20; i++) {
            String slug = i % 2 == 0 ? "iso-a" : "iso-b";
            Reply reply = call(HttpMethod.GET, "/tenant/info", slug, null);

            assertThat(reply.status()).isEqualTo(200);
            assertThat(reply.body()).as("requisição %d", i).contains("\"tenantSlug\":\"" + slug + "\"");
        }
    }

    @Test
    void aRequestNeverInheritsTheTenantOfThePreviousOne() {
        String before = call(HttpMethod.GET, "/platform/test/tenant-context", null, null).body();

        assertThat(call(HttpMethod.GET, "/tenant/info", "iso-a", null).status()).isEqualTo(200);
        Reply withoutTenant = call(HttpMethod.GET, "/tenant/info", null, null);
        String after = call(HttpMethod.GET, "/platform/test/tenant-context", null, null).body();

        assertThat(withoutTenant.status()).isEqualTo(400);
        assertThat(withoutTenant.body()).contains("\"code\":\"TENANT_REQUIRED\"");
        assertThat(threadOf(after)).as("a mesma thread do Tomcat, reaproveitada").isEqualTo(threadOf(before));
        assertThat(after).as("nada herdado da requisição da iso-a").endsWith("|nenhuma");
    }

    @Test
    void theLoginOfOneTenantCannotEnterTheDatabaseOfAnother() throws Exception {
        TenantConnectionView a = registry.findConnection("iso-a").orElseThrow();
        TenantConnectionView b = registry.findConnection("iso-b").orElseThrow();
        String passwordOfA = cipher.decrypt(a.dbPasswordEncrypted(), a.slug());

        // Controle: o login da A entra no banco da A (a senha é boa).
        try (Connection own = DriverManager.getConnection(a.jdbcUrl(), a.dbUsername(), passwordOfA);
             ResultSet result = own.createStatement().executeQuery("select tenant_slug from tenant_metadata")) {
            assertThat(result.next()).isTrue();
            assertThat(result.getString(1)).isEqualTo("iso-a");
        }
        // O mesmo login, a mesma senha, no banco da B: o Postgres recusa (REVOKE CONNECT, ADR 0004).
        assertThatThrownBy(() -> DriverManager.getConnection(b.jdbcUrl(), a.dbUsername(), passwordOfA).close())
                .hasMessageContaining("permission denied for database \"" + b.dbName() + "\"");
    }

    @Test
    void platformResponsesCarryNoCredentialsNorOperationalData() {
        Reply list = call(HttpMethod.GET, "/platform/tenants", null, null);
        String id = firstMatch(list.body(), "\"id\":\"([^\"]+)\",\"slug\":\"iso-a\"");
        Reply detail = call(HttpMethod.GET, "/platform/tenants/" + id, null, null);

        for (Reply reply : new Reply[]{list, detail}) {
            assertThat(reply.status()).isEqualTo(200);
            assertThat(reply.body().toLowerCase())
                    .doesNotContain("password")          // nem a senha cifrada
                    .doesNotContain("parking_iso")       // nem banco ou login da Empresa
                    .doesNotContain("provisionedat");    // nada lido do banco da Empresa (RN-05)
        }
    }

    private static String threadOf(String probe) {
        return probe.substring(0, probe.indexOf('|'));
    }

    private static String firstMatch(String text, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(text);
        assertThat(matcher.find()).as("procurando %s", regex).isTrue();
        return matcher.group(1);
    }
}
