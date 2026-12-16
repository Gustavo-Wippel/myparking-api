package com.myparking.api;

import com.myparking.api.platform.TenantConnectionView;
import com.myparking.api.tenancy.TenancySettings;
import com.myparking.api.tenancy.TenantRegistry;
import com.myparking.api.tenancy.crypto.CredentialCipher;
import com.myparking.api.tenancy.provisioning.ConnectionLimitRunner;
import com.myparking.api.tenancy.provisioning.TenantDatabaseProvisioner;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * O limite de conexões para N instâncias (análise 005, RF-04; ADR 0022) e o experimento das três
 * instâncias: o {@code CONNECTION LIMIT} é do SERVIDOR e soma todas as instâncias, enquanto o pool é de
 * cada uma. Cada "instância" aqui são 5 conexões abertas com o login da aplicação, como o pool cheio de
 * uma API.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ConnectionLimitIT extends AbstractIntegrationTest {

    private static final String ACTIVE = "limite-ativa";
    private static final String SUSPENDED = "limite-suspensa";
    /** O {@code too_many_connections} do Postgres: "too many connections for role". */
    private static final String TOO_MANY_CONNECTIONS = "53300";
    /** O limite fixo de antes do ADR 0022. */
    private static final int OLD_LIMIT = 10;

    @Autowired
    private TenantRegistry registry;

    @Autowired
    private TenantDatabaseProvisioner provisioner;

    @Autowired
    private CredentialCipher cipher;

    @BeforeAll
    void createTenants() throws SQLException {
        createTenant("Limite Ativa", ACTIVE, "50050050000232");
        createTenant("Limite Suspensa", SUSPENDED, "50050050000313");
        try (Connection auth = authDatabase();
             PreparedStatement sql = auth.prepareStatement("select id from tenant where slug = ?")) {
            sql.setString(1, SUSPENDED);
            try (ResultSet row = sql.executeQuery()) {
                row.next();
                assertThat(call(HttpMethod.POST, "/platform/tenants/" + row.getString(1) + "/suspend", null,
                        "{\"reason\":\"Teste do limite de conexões\"}").status()).isEqualTo(200);
            }
        }
    }

    @Test
    void theProvisioningAppliesTheLimitForTheConfiguredInstances() throws SQLException {
        // No perfil de teste, 1 instância: 1 × 5 + 2.
        assertThat(connectionLimitOf(ACTIVE)).isEqualTo(7);
    }

    @Test
    void threeInstancesExhaustTheOldLimitAndFitTheNewOne() throws SQLException {
        TenantConnectionView tenant = registry.findConnection(ACTIVE).orElseThrow();
        int threeInstances = 3 * TenancySettings.POOL_SIZE;

        // Antes: o limite fixo de 10. A 11ª conexão (a 1ª da terceira instância) é recusada pelo servidor.
        provisioner.applyConnectionLimit(tenant.dbUsername(), OLD_LIMIT);
        Attempt before = openConnections(tenant, threeInstances);
        assertThat(before.opened()).isEqualTo(OLD_LIMIT);
        assertThat(before.refusedWith()).isEqualTo(TOO_MANY_CONNECTIONS);

        // Depois: N = 3, limite 3 × 5 + 2 = 17. As três instâncias cabem, com folga de 2.
        provisioner.applyConnectionLimit(tenant.dbUsername(), new TenancySettings(3, Duration.ofMinutes(10)).connectionLimit());
        Attempt after = openConnections(tenant, threeInstances);
        assertThat(after.opened()).isEqualTo(threeInstances);
        assertThat(after.refusedWith()).isNull();

        // Volta ao limite do perfil de teste: a ordem dos testes da classe não é garantida.
        provisioner.applyConnectionLimit(tenant.dbUsername(), 7);
    }

    /** N mudou entre duas subidas: a subida reaplica o limite em todas as provisionadas, suspensas inclusive. */
    @Test
    void theStartupReappliesTheLimitToEveryProvisionedTenantEvenTheSuspended() throws SQLException {
        new ConnectionLimitRunner(registry, provisioner, new TenancySettings(4, Duration.ofMinutes(10))).run(null);

        assertThat(connectionLimitOf(ACTIVE)).isEqualTo(22);
        assertThat(connectionLimitOf(SUSPENDED)).isEqualTo(22);

        // Volta ao limite do perfil de teste, para não vazar para os outros testes desta classe.
        new ConnectionLimitRunner(registry, provisioner, new TenancySettings(1, Duration.ofMinutes(10))).run(null);
        assertThat(connectionLimitOf(ACTIVE)).isEqualTo(7);
    }

    private record Attempt(int opened, String refusedWith) {
    }

    /** Abre até {@code count} conexões com o login da aplicação; para na primeira recusa. Fecha todas no fim. */
    private Attempt openConnections(TenantConnectionView tenant, int count) throws SQLException {
        String password = cipher.decrypt(tenant.dbPasswordEncrypted(), tenant.slug());
        List<Connection> open = new ArrayList<>();
        try {
            for (int i = 0; i < count; i++) {
                try {
                    open.add(DriverManager.getConnection(tenant.jdbcUrl(), tenant.dbUsername(), password));
                } catch (SQLException e) {
                    return new Attempt(open.size(), e.getSQLState());
                }
            }
            return new Attempt(open.size(), null);
        } finally {
            for (Connection connection : open) {
                connection.close();
            }
        }
    }

    private int connectionLimitOf(String slug) throws SQLException {
        try (Connection c = tenantDatabaseAsSuperuser(slug);
             PreparedStatement sql = c.prepareStatement("SELECT rolconnlimit FROM pg_roles WHERE rolname = ?")) {
            sql.setString(1, registry.findConnection(slug).orElseThrow().dbUsername());
            try (ResultSet row = sql.executeQuery()) {
                row.next();
                return row.getInt(1);
            }
        }
    }
}
