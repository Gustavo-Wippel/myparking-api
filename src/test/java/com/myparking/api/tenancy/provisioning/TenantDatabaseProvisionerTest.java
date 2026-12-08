package com.myparking.api.tenancy.provisioning;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Só a parte sem banco. O provisionamento em si foi verificado contra o postgres-tenants real
 * (T2.4b) e ganha um teste automatizado com Testcontainers na T6.1.
 */
class TenantDatabaseProvisionerTest {

    @Test
    void quotesAnIdentifier() {
        assertThat(TenantDatabaseProvisioner.quote("parking_demo_a")).isEqualTo("\"parking_demo_a\"");
    }

    @Test
    void doublesInnerQuotesSoTheNameCannotCloseTheIdentifier() {
        // Segunda camada: mesmo que um nome escapasse da lista permitida, a aspa não "fecharia" o identificador.
        assertThat(TenantDatabaseProvisioner.quote("x\"; DROP DATABASE autenticador; --"))
                .isEqualTo("\"x\"\"; DROP DATABASE autenticador; --\"");
    }
}
