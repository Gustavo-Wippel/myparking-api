package com.myparking.api;

import com.myparking.api.platform.TenantConnectionView;
import com.myparking.api.tenancy.TenantDatabaseNames;
import com.myparking.api.tenancy.TenantRegistry;
import com.myparking.api.tenancy.provisioning.TenantFlyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Menor privilégio de verdade (análise 005, RN-09; ADR 0021): o login que atende as requisições só lê e
 * grava dados. A prova vem do que o próprio Postgres DIZ, no catálogo, e de tentativas reais que ele
 * recusa com {@code 42501} (<i>insufficient_privilege</i>), e não da ausência de erro.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TenantPrivilegesIT extends AbstractIntegrationTest {

    private static final String SLUG = "privilegios";
    private static final TenantDatabaseNames NAMES = TenantDatabaseNames.fromSlug(SLUG);
    private static final String INSUFFICIENT_PRIVILEGE = "42501";

    /** As tabelas do domínio, que a aplicação lê e grava. */
    private static final List<String> DOMAIN_TABLES = List.of(
            "unit", "price_table_version", "stay", "tenant_user", "operator_unit");

    @Autowired
    private TenantRegistry registry;

    @Autowired
    private TenantFlyway flyway;

    @BeforeAll
    void createTenantThroughTheRealFlow() {
        createTenant("Privilégios", SLUG, "50050050000151");
    }

    @Test
    void theRegistryKeepsTheAppLoginAndTheOwnerHasNoLogin() throws SQLException {
        assertThat(connection().dbUsername()).isEqualTo(NAMES.appLogin());
        try (Connection c = tenantDatabaseAsSuperuser(SLUG);
             PreparedStatement sql = c.prepareStatement("SELECT rolcanlogin FROM pg_roles WHERE rolname = ?")) {
            sql.setString(1, NAMES.ownerRole());
            try (ResultSet row = sql.executeQuery()) {
                assertThat(row.next()).isTrue();
                assertThat(row.getBoolean(1)).as("o dono não tem login").isFalse();
            }
        }
    }

    @Test
    void everyTableBelongsToTheOwner() throws SQLException {
        List<String> notOwned = new ArrayList<>();
        try (Connection c = tenantDatabaseAsSuperuser(SLUG);
             Statement sql = c.createStatement();
             ResultSet rows = sql.executeQuery("SELECT tablename, tableowner FROM pg_tables WHERE schemaname = 'public'")) {
            while (rows.next()) {
                if (!NAMES.ownerRole().equals(rows.getString(2))) {
                    notOwned.add(rows.getString(1) + " → " + rows.getString(2));
                }
            }
        }
        assertThat(notOwned).isEmpty();
    }

    @Test
    void theAppHasOnlyDmlOnTheDomainTables() throws SQLException {
        for (String table : DOMAIN_TABLES) {
            assertThat(privileges(table)).as(table).containsExactly("SELECT", "INSERT", "UPDATE", "DELETE");
        }
    }

    @Test
    void theAppOnlyReadsTheMetadataAndNeverTouchesTheMigrationHistory() throws SQLException {
        assertThat(privileges("tenant_metadata")).containsExactly("SELECT");
        // O Flyway cria a flyway_schema_history como o dono, e ela herdaria o privilégio padrão:
        // sem o REVOKE do provisionamento, a aplicação poderia apagar o histórico de migrations.
        assertThat(privileges("flyway_schema_history")).isEmpty();
    }

    /** O experimento da análise: o que um bug ou uma injeção de SQL tentaria com o login das requisições. */
    @ParameterizedTest(name = "recusado ao login da aplicação: {0}")
    @ValueSource(strings = {
            "DROP TABLE stay",
            "TRUNCATE stay",
            "ALTER TABLE unit ADD COLUMN x integer",
            "CREATE TABLE intrusa (id integer)",
            "UPDATE tenant_metadata SET tenant_slug = 'outra'",
            "DELETE FROM flyway_schema_history"})
    void theAppCannotChangeTheStructureNorTheProtectedTables(String command) throws SQLException {
        try (Connection app = tenantDatabase(SLUG); Statement sql = app.createStatement()) {
            assertThatThrownBy(() -> sql.execute(command))
                    .isInstanceOf(SQLException.class)
                    .extracting(e -> ((SQLException) e).getSQLState())
                    .isEqualTo(INSUFFICIENT_PRIVILEGE);
        }
    }

    /**
     * Uma tabela que uma migration futura criar (como o dono) já nasce com DML para a aplicação, sem
     * nenhum GRANT na migration: é o efeito do ALTER DEFAULT PRIVILEGES.
     */
    @Test
    void aTableTheOwnerCreatesLaterIsAlreadyUsableByTheApp() throws SQLException {
        try (Connection owner = flyway.asOwner(connection().jdbcUrl(), NAMES).getConnection();
             Statement sql = owner.createStatement()) {
            sql.execute("CREATE TABLE futura (id bigint GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, nome text)");
        }
        try (Connection app = tenantDatabase(SLUG); Statement sql = app.createStatement()) {
            // A coluna identity gera o id sem GRANT na sequência (diferente do antigo serial).
            sql.execute("INSERT INTO futura (nome) VALUES ('ok')");
            try (ResultSet row = sql.executeQuery("SELECT count(*) FROM futura")) {
                row.next();
                assertThat(row.getInt(1)).isEqualTo(1);
            }
        } finally {
            try (Connection owner = flyway.asOwner(connection().jdbcUrl(), NAMES).getConnection();
                 Statement sql = owner.createStatement()) {
                sql.execute("DROP TABLE futura");
            }
        }
    }

    /**
     * O provisionador conecta no banco da Empresa (para as migrations, Q26 da análise 005), mas sem
     * assumir o papel dono não enxerga nenhum dado: as tabelas são do dono, e PUBLIC não tem privilégio.
     */
    @Test
    void theProvisionerConnectsButSeesNoDataWithoutAssumingTheOwner() throws SQLException {
        try (Connection provisioner = DriverManager.getConnection(
                connection().jdbcUrl(), "parking_provisioner", PROVISIONER_PASSWORD);
             Statement sql = provisioner.createStatement()) {
            assertThatThrownBy(() -> sql.executeQuery("SELECT * FROM stay"))
                    .isInstanceOf(SQLException.class)
                    .extracting(e -> ((SQLException) e).getSQLState())
                    .isEqualTo(INSUFFICIENT_PRIVILEGE);
        }
    }

    private TenantConnectionView connection() {
        return registry.findConnection(SLUG).orElseThrow();
    }

    /** Os privilégios do login da aplicação numa tabela, segundo o próprio Postgres. */
    private List<String> privileges(String table) throws SQLException {
        List<String> granted = new ArrayList<>();
        try (Connection c = tenantDatabaseAsSuperuser(SLUG)) {
            for (String privilege : List.of("SELECT", "INSERT", "UPDATE", "DELETE", "TRUNCATE", "REFERENCES", "TRIGGER")) {
                try (PreparedStatement sql = c.prepareStatement("SELECT has_table_privilege(?, ?, ?)")) {
                    sql.setString(1, NAMES.appLogin());
                    sql.setString(2, "public." + table);
                    sql.setString(3, privilege);
                    try (ResultSet row = sql.executeQuery()) {
                        row.next();
                        if (row.getBoolean(1)) {
                            granted.add(privilege);
                        }
                    }
                }
            }
        }
        return granted;
    }
}
