package com.myparking.api.tenancy.provisioning;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProvisioningPropertiesTest {

    private static final Duration TEN_MINUTES = Duration.ofMinutes(10);

    @Test
    void buildsTheJdbcUrlOfADatabaseOnTheTenantsServer() {
        var properties = new ProvisioningProperties("localhost", 5433, "postgres", "parking_provisioner", "x",
                TEN_MINUTES);

        assertThat(properties.jdbcUrl("parking_demo_a"))
                .isEqualTo("jdbc:postgresql://localhost:5433/parking_demo_a?ApplicationName=myparking-provisioner"
                        + "&connectTimeout=10&socketTimeout=60&logServerErrorDetail=false");
    }

    @Test
    void refusesAnEnvironmentVariableThatWasNotDefined() {
        // É o que o Spring entrega quando PROVISIONER_DB_PASSWORD não existe.
        assertThatThrownBy(() -> new ProvisioningProperties(
                "localhost", 5433, "postgres", "parking_provisioner", "${PROVISIONER_DB_PASSWORD}", TEN_MINUTES))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("myparking.provisioning.password")
                .hasMessageNotContaining("PROVISIONER_DB_PASSWORD"); // cita a propriedade, não o valor
    }

    @Test
    void refusesAStaleIntervalShorterThanTheMinimum() {
        assertThatThrownBy(() -> new ProvisioningProperties(
                "localhost", 5433, "postgres", "parking_provisioner", "x", Duration.ofMinutes(1)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("stale-after");
    }
}
