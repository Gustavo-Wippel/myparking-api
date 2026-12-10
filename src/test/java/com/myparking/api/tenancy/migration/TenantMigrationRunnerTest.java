package com.myparking.api.tenancy.migration;

import com.myparking.api.platform.TenantConnectionView;
import com.myparking.api.tenancy.TenantAvailability;
import com.myparking.api.tenancy.TenantRegistry;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** O laço da subida, com o Flyway simulado: a falha de uma Empresa fica com ela. */
class TenantMigrationRunnerTest {

    private final TenantRegistry registry = mock(TenantRegistry.class);
    private final TenantMigrator migrator = mock(TenantMigrator.class);
    private final TenantAvailability availability = new TenantAvailability();
    private final TenantMigrationRunner runner = new TenantMigrationRunner(registry, migrator, availability);

    private final TenantConnectionView a = tenant("demo-a");
    private final TenantConnectionView b = tenant("demo-b");
    private final TenantConnectionView c = tenant("demo-c");

    @Test
    void aFailureInOneTenantDoesNotStopTheOthers() {
        when(registry.findActiveConnections()).thenReturn(List.of(a, b, c));
        when(migrator.migrate(a)).thenReturn(new TenantMigrator.Result(1, "2"));
        when(migrator.migrate(b)).thenThrow(new FlywayException("checksum alterado na V1"));
        when(migrator.migrate(c)).thenReturn(new TenantMigrator.Result(1, "2"));

        runner.run(null);

        verify(migrator).migrate(c); // seguiu depois da falha da demo-b
        assertThat(availability.isAvailable("demo-a")).isTrue();
        assertThat(availability.isAvailable("demo-b")).as("só a que falhou").isFalse();
        assertThat(availability.isAvailable("demo-c")).isTrue();
        assertThat(MDC.get("tenant")).as("nada sobra no MDC da thread da subida").isNull();
    }

    @Test
    void withoutActiveTenantsThereIsNothingToDo() {
        when(registry.findActiveConnections()).thenReturn(List.of());

        runner.run(null);

        verify(registry).findActiveConnections();
    }

    private static TenantConnectionView tenant(String slug) {
        return new TenantConnectionView(slug, "localhost", 5433, "parking_" + slug.replace('-', '_'),
                "parking_" + slug.replace('-', '_') + "_user", new byte[]{1});
    }
}
