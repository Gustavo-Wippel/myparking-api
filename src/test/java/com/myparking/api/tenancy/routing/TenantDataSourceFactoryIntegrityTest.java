package com.myparking.api.tenancy.routing;

import com.myparking.api.shared.observability.JdbcObservation;
import com.myparking.api.tenancy.TenantAvailability;
import com.myparking.api.tenancy.TenantRegistry;
import com.myparking.api.tenancy.TenantUnavailableException;
import com.myparking.api.tenancy.crypto.CredentialCipher;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A verificação de integridade (P2) com o banco simulado: o que a tenant_metadata "diz". */
class TenantDataSourceFactoryIntegrityTest {

    private final TenantAvailability availability = new TenantAvailability();
    private final TenantDataSourceFactory factory = new TenantDataSourceFactory(
            mock(TenantRegistry.class), mock(CredentialCipher.class), availability,
            JdbcObservation.with(ObservationRegistry.NOOP), new SimpleMeterRegistry());

    @Test
    void theRightDatabasePasses() throws Exception {
        assertThatCode(() -> factory.verifyIntegrity(databaseOwnedBy("demo-a"), "demo-a", "parking_demo_a"))
                .doesNotThrowAnyException();
        assertThat(availability.isAvailable("demo-a")).isTrue();
    }

    @Test
    void aDatabaseOfAnotherTenantIsRefusedAndTheTenantBecomesUnavailable() throws Exception {
        // O cadastro da demo-a aponta para o banco que diz ser da demo-b.
        assertThatThrownBy(() -> factory.verifyIntegrity(databaseOwnedBy("demo-b"), "demo-a", "parking_demo_b"))
                .isInstanceOf(TenantUnavailableException.class);

        assertThat(availability.isAvailable("demo-a")).as("indisponível até reiniciar").isFalse();
        assertThat(availability.isAvailable("demo-b")).as("a dona do banco não é afetada").isTrue();
    }

    @Test
    void aDatabaseWithoutTheMetadataRowIsRefusedToo() throws Exception {
        assertThatThrownBy(() -> factory.verifyIntegrity(databaseOwnedBy(null), "demo-a", "parking_demo_a"))
                .isInstanceOf(TenantUnavailableException.class);

        assertThat(availability.isAvailable("demo-a")).isFalse();
    }

    @Test
    void aFailingQueryIsUnavailableButNotMarked() throws Exception {
        DataSource pool = mock(DataSource.class);
        when(pool.getConnection()).thenThrow(new SQLException("o banco caiu no meio"));

        assertThatThrownBy(() -> factory.verifyIntegrity(pool, "demo-a", "parking_demo_a"))
                .isInstanceOf(TenantUnavailableException.class);

        assertThat(availability.isAvailable("demo-a")).as("pode ser só uma queda: tenta de novo").isTrue();
    }

    /** Um banco cuja tenant_metadata diz {@code owner} ({@code null} = sem linha). */
    private static DataSource databaseOwnedBy(String owner) throws SQLException {
        ResultSet result = mock(ResultSet.class);
        when(result.next()).thenReturn(owner != null);
        when(result.getString(1)).thenReturn(owner);
        PreparedStatement statement = mock(PreparedStatement.class);
        when(statement.executeQuery()).thenReturn(result);
        Connection connection = mock(Connection.class);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        DataSource pool = mock(DataSource.class);
        when(pool.getConnection()).thenReturn(connection);
        return pool;
    }
}
