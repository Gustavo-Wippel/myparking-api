package com.myparking.api.tenancy.provisioning;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProvisioningPropertiesTest {

    @Test
    void buildsTheJdbcUrlOfADatabaseOnTheTenantsServer() {
        var properties = new ProvisioningProperties("localhost", 5433, "postgres", "parking_provisioner", "x");

        assertThat(properties.jdbcUrl("parking_demo_a"))
                .isEqualTo("jdbc:postgresql://localhost:5433/parking_demo_a?ApplicationName=myparking-provisioner");
    }

    @Test
    void refusesAnEnvironmentVariableThatWasNotDefined() {
        // É o que o Spring entrega quando PROVISIONER_DB_PASSWORD não existe.
        assertThatThrownBy(() -> new ProvisioningProperties(
                "localhost", 5433, "postgres", "parking_provisioner", "${PROVISIONER_DB_PASSWORD}"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("myparking.provisioning.password")
                .hasMessageNotContaining("PROVISIONER_DB_PASSWORD"); // cita a propriedade, não o valor
    }
}
