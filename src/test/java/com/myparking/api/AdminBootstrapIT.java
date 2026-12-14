package com.myparking.api;

import com.myparking.api.platform.auth.AdminBootstrap;
import com.myparking.api.platform.auth.User;
import com.myparking.api.platform.auth.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** O primeiro Admin e as restrições da tabela de Usuários no autenticador (T1.3, RF-14, RN-01, RN-18). */
class AdminBootstrapIT extends AbstractIntegrationTest {

    @Autowired
    private UserRepository users;

    @Autowired
    private AdminBootstrap bootstrap;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void theFirstStartupCreatesTheAdminWithTheHashedPassword() throws SQLException {
        User admin = users.findByEmail(ADMIN_EMAIL).orElseThrow();

        assertThat(admin.isPlatformAdmin()).isTrue();
        assertThat(admin.getPasswordHash()).hasValueSatisfying(hash -> {
            assertThat(hash).startsWith("{argon2}$argon2id$");
            assertThat(passwordEncoder.matches(ADMIN_PASSWORD, hash)).isTrue();
        });
        try (Connection auth = authDatabase(); Statement sql = auth.createStatement();
             ResultSet rows = sql.executeQuery("select count(*) from app_user where password_hash like '%"
                     + ADMIN_PASSWORD + "%'")) {
            rows.next();
            assertThat(rows.getLong(1)).as("a senha nunca é gravada em texto").isZero();
        }
    }

    @Test
    void aSecondStartupDoesNotCreateAnotherAdmin() throws SQLException {
        bootstrap.run(new DefaultApplicationArguments());

        try (Connection auth = authDatabase(); Statement sql = auth.createStatement();
             ResultSet rows = sql.executeQuery("select count(*) from app_user where platform_admin")) {
            rows.next();
            assertThat(rows.getLong(1)).isEqualTo(1);
        }
    }

    @Test
    void theDatabaseRefusesAnEmailThatIsNotNormalized() throws SQLException {
        try (Connection auth = authDatabase(); Statement sql = auth.createStatement()) {
            assertThatThrownBy(() -> sql.executeUpdate(insertUser("Admin@MyParking.test")))
                    .hasMessageContaining("ck_app_user_email");
            assertThatThrownBy(() -> sql.executeUpdate(insertUser(" outro@myparking.test")))
                    .hasMessageContaining("ck_app_user_email");
        }
    }

    @Test
    void theSameEmailCannotExistTwice() throws SQLException {
        try (Connection auth = authDatabase(); Statement sql = auth.createStatement()) {
            assertThatThrownBy(() -> sql.executeUpdate(insertUser(ADMIN_EMAIL)))
                    .hasMessageContaining("uk_app_user_email");
        }
    }

    @Test
    void anEmailIsFoundWhateverTheCaseItWasTypedIn() {
        assertThat(users.findByEmail(User.normalizeEmail("  ADMIN@MyParking.Test "))).isPresent();
    }

    private static String insertUser(String email) {
        return "insert into app_user (id, email, version, created_at, updated_at) "
                + "values (gen_random_uuid(), '" + email + "', 0, now(), now())";
    }
}
