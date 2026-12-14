package com.myparking.api.tenancy;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** O {@code callAs}: entrar no banco de uma Empresa fora de uma rota de Empresa (T3.2). */
class TenantContextTest {

    @AfterEach
    void clean() {
        TenantContext.clear();
    }

    @Test
    void runsInTheTenantAndLeavesTheThreadClean() {
        String seen = TenantContext.callAs("demo-a", () -> TenantContext.current().orElseThrow());

        assertThat(seen).isEqualTo("demo-a");
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    void leavesTheThreadCleanEvenAfterAnException() {
        assertThatThrownBy(() -> TenantContext.callAs("demo-a", () -> {
            throw new IllegalStateException("falhou");
        })).hasMessage("falhou");

        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    void insideTheSameTenantItJustRunsAndKeepsTheTenant() {
        TenantContext.set("demo-a");

        TenantContext.callAs("demo-a", () -> "ok");

        assertThat(TenantContext.current()).contains("demo-a");
    }

    @Test
    void neverSwitchesToAnotherTenant() {
        TenantContext.set("demo-a");

        assertThatThrownBy(() -> TenantContext.callAs("demo-b", () -> "nunca"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(TenantContext.current()).contains("demo-a");
    }
}
