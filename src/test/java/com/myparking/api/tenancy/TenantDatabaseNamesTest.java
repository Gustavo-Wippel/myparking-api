package com.myparking.api.tenancy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TenantDatabaseNamesTest {

    @Test
    void derivesDatabaseAndBothRolesFromSlug() {
        TenantDatabaseNames names = TenantDatabaseNames.fromSlug("centro-sul");

        assertThat(names.databaseName()).isEqualTo("parking_centro_sul");
        assertThat(names.ownerRole()).isEqualTo("parking_centro_sul_owner");
        assertThat(names.appLogin()).isEqualTo("parking_centro_sul_app");
    }

    @Test
    void longestSlugStillFitsTheIdentifierRule() {
        TenantDatabaseNames names = TenantDatabaseNames.fromSlug("x".repeat(45));

        // "parking_" + 45 + "_owner" = 59 caracteres: dentro dos 63 do PostgreSQL (achado da revisão da
        // análise 005: com a regra antiga, {1,50}, este nome era recusado).
        assertThat(names.ownerRole()).hasSize(59).matches("^parking_[a-z0-9_]{1,51}$");
        assertThat(names.appLogin()).hasSize(57);
    }

    @ParameterizedTest(name = "slug recusado: \"{0}\"")
    @NullAndEmptySource
    @ValueSource(strings = {"Centro", "centro_sul", "estação", "x; DROP DATABASE autenticador", "-a", "a-", "a--b"})
    void refusesSlugOutsideThePattern(String slug) {
        assertThatThrownBy(() -> TenantDatabaseNames.fromSlug(slug))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("DROP"); // o valor recebido nunca entra na mensagem
    }

    @Test
    void refusesSlugLongerThan45() {
        assertThatThrownBy(() -> TenantDatabaseNames.fromSlug("x".repeat(46)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesUnsafeNamesEvenWhenBuiltDirectly() {
        // Ex.: valores lidos de um cadastro adulterado. O construtor compacto confere também.
        assertThatThrownBy(() -> new TenantDatabaseNames("parking_x; DROP DATABASE y", "parking_x_owner", "parking_x_app"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TenantDatabaseNames("parking_x", "postgres", "parking_x_app"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TenantDatabaseNames("parking_x", "parking_x_owner", "parking_" + "x".repeat(52)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
