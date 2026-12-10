package com.myparking.api.tenancy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TenantDatabaseNamesTest {

    @Test
    void derivesDatabaseAndLoginFromSlug() {
        TenantDatabaseNames names = TenantDatabaseNames.fromSlug("centro-sul");

        assertThat(names.databaseName()).isEqualTo("parking_centro_sul");
        assertThat(names.username()).isEqualTo("parking_centro_sul_user");
    }

    @Test
    void longestSlugStillFitsTheIdentifierRule() {
        TenantDatabaseNames names = TenantDatabaseNames.fromSlug("x".repeat(45));

        // "parking_" + 45 + "_user" = 58 caracteres: dentro dos 63 do PostgreSQL.
        assertThat(names.username()).hasSize(58).matches("^parking_[a-z0-9_]{1,50}$");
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
        assertThatThrownBy(() -> new TenantDatabaseNames("parking_x; DROP DATABASE y", "parking_x_user"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TenantDatabaseNames("parking_x", "postgres"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
