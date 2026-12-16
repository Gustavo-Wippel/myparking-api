package com.myparking.api.platform;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** As transições de status da Empresa (ADR 0006), sem banco: é só o objeto. */
class TenantTest {

    private static final UUID ADMIN = UUID.randomUUID();

    private static Tenant newTenant() {
        return new Tenant("centro", "Estacionamento Centro", "11222333000181",
                "localhost", 5433, "parking_centro", "parking_centro_user", ADMIN);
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
        assertThatThrownBy(() -> active.activate(new byte[] {2})).isInstanceOf(TenantStatusConflictException.class);
        assertThatThrownBy(() -> active.fail("x")).isInstanceOf(TenantStatusConflictException.class);
        assertThatThrownBy(() -> failed.activate(new byte[] {2})).isInstanceOf(TenantStatusConflictException.class);
        assertThat(active.getDbPasswordEncrypted()).containsExactly(1);
    }

    @Test
    void restartProvisioningTakesAFailedTenantBackToProvisioning() {
        Tenant tenant = newTenant();
        tenant.fail("Falha ao provisionar o banco parking_centro (ConnectException)");

        tenant.restartProvisioning(ADMIN);

        assertThat(tenant.getStatus()).isEqualTo(TenantStatus.PROVISIONING);
        assertThat(tenant.getStatusHistory()).extracting(TenantStatusHistory::getNewStatus)
                .containsExactly(TenantStatus.PROVISIONING, TenantStatus.FAILED, TenantStatus.PROVISIONING);
        assertThat(tenant.getStatusHistory()).last()
                .satisfies(line -> assertThat(line.getPreviousStatus()).isEqualTo(TenantStatus.FAILED));
    }

    @Test
    void onlyAFailedTenantCanBeReprocessed() {
        Tenant provisioning = newTenant();
        Tenant active = newTenant();
        active.activate(new byte[] {1});

        assertThatThrownBy(() -> provisioning.restartProvisioning(ADMIN))
                .isInstanceOf(TenantStatusConflictException.class)
                .hasMessageContaining("PROVISIONING -> PROVISIONING");
        assertThatThrownBy(() -> active.restartProvisioning(ADMIN))
                .isInstanceOfSatisfying(TenantStatusConflictException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo("TENANT_STATUS_CONFLICT"));
        assertThat(active.getStatus()).isEqualTo(TenantStatus.ACTIVE);
    }

    @Test
    void suspendAndReactivateKeepTheSamePasswordAndRecordTheHistory() {
        Tenant tenant = newTenant();
        tenant.activate(new byte[] {7});

        tenant.suspend("Fatura em atraso", ADMIN);
        assertThat(tenant.getStatus()).isEqualTo(TenantStatus.SUSPENDED);
        tenant.reactivate(null, ADMIN);

        assertThat(tenant.getStatus()).isEqualTo(TenantStatus.ACTIVE);
        assertThat(tenant.getDbPasswordEncrypted()).as("o mesmo banco, a mesma senha (RN-07)").containsExactly(7);
        assertThat(tenant.getStatusHistory()).extracting(TenantStatusHistory::getNewStatus)
                .containsExactly(TenantStatus.PROVISIONING, TenantStatus.ACTIVE, TenantStatus.SUSPENDED, TenantStatus.ACTIVE);
        assertThat(tenant.getStatusHistory().get(2).getReason()).isEqualTo("Fatura em atraso");
    }

    @Test
    void everySuspensionNeedsAReason() {
        Tenant tenant = newTenant();
        tenant.activate(new byte[] {1});

        assertThatThrownBy(() -> tenant.suspend("  ", ADMIN)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tenant.suspend(null, ADMIN)).isInstanceOf(IllegalArgumentException.class);
        assertThat(tenant.getStatus()).isEqualTo(TenantStatus.ACTIVE);
    }

    @Test
    void onlyActiveOrFailedCanBeSuspended() {
        Tenant provisioning = newTenant();
        Tenant suspended = newTenant();
        suspended.activate(new byte[] {1});
        suspended.suspend("x", ADMIN);

        assertThatThrownBy(() -> provisioning.suspend("criada por engano", ADMIN))
                .isInstanceOf(TenantStatusConflictException.class)
                .hasMessageContaining("PROVISIONING -> SUSPENDED")
                .hasMessageContaining("exige uma Empresa ACTIVE ou FAILED");
        assertThatThrownBy(() -> suspended.suspend("de novo", ADMIN)).isInstanceOf(TenantStatusConflictException.class);
    }

    @Test
    void onlyASuspendedTenantCanBeReactivated() {
        Tenant active = newTenant();
        active.activate(new byte[] {1});

        assertThatThrownBy(() -> active.reactivate(null, ADMIN))
                .isInstanceOf(TenantStatusConflictException.class)
                .hasMessageContaining("ACTIVE -> ACTIVE");
    }

    @Test
    void aTenantSuspendedAfterFailingWasGivenUpAndCannotBeReactivated() {
        Tenant tenant = newTenant();
        tenant.fail("Falha ao provisionar");
        tenant.suspend("Desistimos desta Empresa", ADMIN);

        assertThatThrownBy(() -> tenant.reactivate(null, ADMIN))
                .isInstanceOf(TenantStatusConflictException.class)
                .hasMessageContaining("nunca foi provisionada");
        assertThat(tenant.getStatus()).isEqualTo(TenantStatus.SUSPENDED);
    }
}
