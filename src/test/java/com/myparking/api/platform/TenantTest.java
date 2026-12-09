package com.myparking.api.platform;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** As transições de status da Empresa (ADR 0006), sem banco: é só o objeto. */
class TenantTest {

    private static Tenant newTenant() {
        return new Tenant("centro", "Estacionamento Centro", "11222333000181",
                "localhost", 5433, "parking_centro", "parking_centro_user");
    }

    @Test
    void startsInProvisioningWithTheFirstHistoryLine() {
        Tenant tenant = newTenant();

        assertThat(tenant.getStatus()).isEqualTo(TenantStatus.PROVISIONING);
        assertThat(tenant.getDbPasswordEncrypted()).isNull();
        assertThat(tenant.getStatusHistory()).singleElement().satisfies(line -> {
            assertThat(line.getPreviousStatus()).isNull();
            assertThat(line.getNewStatus()).isEqualTo(TenantStatus.PROVISIONING);
        });
    }

    @Test
    void activateStoresThePasswordAndRecordsTheTransition() {
        Tenant tenant = newTenant();

        tenant.activate(new byte[] {1, 2, 3});

        assertThat(tenant.getStatus()).isEqualTo(TenantStatus.ACTIVE);
        assertThat(tenant.getDbPasswordEncrypted()).containsExactly(1, 2, 3);
        assertThat(tenant.getStatusHistory()).hasSize(2).last().satisfies(line -> {
            assertThat(line.getPreviousStatus()).isEqualTo(TenantStatus.PROVISIONING);
            assertThat(line.getNewStatus()).isEqualTo(TenantStatus.ACTIVE);
        });
    }

    @Test
    void failRecordsTheReasonAndKeepsNoPassword() {
        Tenant tenant = newTenant();

        tenant.fail("Falha ao provisionar o banco parking_centro (PSQLException)");

        assertThat(tenant.getStatus()).isEqualTo(TenantStatus.FAILED);
        assertThat(tenant.getDbPasswordEncrypted()).isNull();
        assertThat(tenant.getStatusHistory()).last().satisfies(line ->
                assertThat(line.getReason()).isEqualTo("Falha ao provisionar o banco parking_centro (PSQLException)"));
    }

    @Test
    void refusesTransitionsOutsideTheDiagram() {
        Tenant active = newTenant();
        active.activate(new byte[] {1});
        Tenant failed = newTenant();
        failed.fail("x");

        // Nada sai de ACTIVE ou FAILED por estes métodos: ativar de novo trocaria a senha em silêncio.
        assertThatThrownBy(() -> active.activate(new byte[] {2})).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> active.fail("x")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> failed.activate(new byte[] {2})).isInstanceOf(IllegalStateException.class);
        assertThat(active.getDbPasswordEncrypted()).containsExactly(1);
    }
}
