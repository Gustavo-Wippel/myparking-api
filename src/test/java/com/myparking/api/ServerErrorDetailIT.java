package com.myparking.api;

import com.myparking.api.tenancy.routing.TenantDataSourceFactory;
import com.myparking.api.tenancy.routing.TenantPool;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * O "Detail" do Postgres fica fora das exceções (plano 006, T2.3; D12 da análise 006).
 *
 * <p>Numa violação de unicidade, o Postgres responde com a mensagem ("duplicate key value violates unique
 * constraint ...") e com um detalhe que repete o valor ("Key (email)=(ana@...) already exists"). Por padrão, o
 * driver junta os dois na mensagem da exceção, e dela o valor iria para o log, para o span e para o Loki. Com
 * {@code logServerErrorDetail=false}, a mensagem fica só com o nome da restrição. Os dois testes passam pelos
 * pools de verdade da API: o do autenticador e um montado pela {@link TenantDataSourceFactory}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ServerErrorDetailIT extends AbstractIntegrationTest {

    private static final String TENANT = "detalhe";
    private static final String PLATE = "DTL1A23";

    @Autowired
    @Qualifier("authDataSource")
    DataSource authDataSource;

    @Autowired
    TenantDataSourceFactory tenantPools;

    @BeforeAll
    void openAStay() {
        createTenant("Detalhe", TENANT, "91391415000199");
        long unit = idOf(call(HttpMethod.POST, "/units", TENANT,
                "{\"name\":\"Centro\",\"address\":\"Rua XV, 100\",\"city\":\"Joinville\",\"state\":\"SC\","
                        + "\"capacity\":{\"car\":10,\"motorcycle\":10}}"), 201);
        String rates = "{\"toleranceMinutes\":15,\"firstHourPrice\":10.00,\"fractionMinutes\":15,"
                + "\"fractionPrice\":3.00,\"dailyCap\":50.00}";
        idOf(call(HttpMethod.PUT, "/units/" + unit + "/price-table", TENANT,
                "{\"car\":" + rates + ",\"motorcycle\":" + rates + "}"), 200);
        idOf(call(HttpMethod.POST, "/units/" + unit + "/stays", TENANT,
                "{\"licensePlate\":\"" + PLATE + "\",\"brand\":\"Fiat\",\"model\":\"Argo\"}"), 201);
    }

    @Test
    void aRepeatedEmailInTheAuthenticatorNamesTheConstraintButNotTheEmail() throws SQLException {
        String email = "detalhe-" + UUID.randomUUID() + "@vazamento.test";
        try (Connection connection = authDataSource.getConnection()) {
            insertUser(connection, email);

            SQLException failure = catchThrowableOfType(SQLException.class, () -> insertUser(connection, email));

            assertThat(failure.getSQLState()).isEqualTo("23505");
            assertThat(failure.getMessage()).contains("uk_app_user_email").doesNotContain(email);
            assertThat(failure.toString()).doesNotContain(email);
        }
    }

    @Test
    void aRepeatedOpenPlateInATenantDatabaseNamesTheIndexButNotThePlate() throws SQLException {
        try (TenantPool pool = tenantPools.create(TENANT);
             Connection connection = pool.connections().getConnection();
             PreparedStatement copy = connection.prepareStatement("""
                     insert into stay (unit_id, price_table_version_id, license_plate, brand, model, vehicle_type,
                                       check_in_at)
                     select unit_id, price_table_version_id, license_plate, brand, model, vehicle_type, check_in_at
                     from stay where license_plate = ?""")) {
            copy.setString(1, PLATE);

            SQLException failure = catchThrowableOfType(SQLException.class, copy::executeUpdate);

            assertThat(failure.getSQLState()).isEqualTo("23505");
            assertThat(failure.getMessage()).contains("ux_stay_open_plate").doesNotContain(PLATE);
        }
    }

    private static void insertUser(Connection connection, String email) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(
                "insert into app_user (id, email, version, created_at, updated_at) values (?, ?, 0, ?, ?)")) {
            Timestamp now = Timestamp.from(Instant.now());
            insert.setObject(1, UUID.randomUUID());
            insert.setString(2, email);
            insert.setTimestamp(3, now);
            insert.setTimestamp(4, now);
            insert.executeUpdate();
        }
    }

    private static long idOf(Reply reply, int status) {
        assertThat(reply.status()).as(reply.body()).isEqualTo(status);
        java.util.regex.Matcher id = java.util.regex.Pattern.compile("^\\{\"id\":(\\d+),").matcher(reply.body());
        assertThat(id.find()).as(reply.body()).isTrue();
        return Long.parseLong(id.group(1));
    }
}
