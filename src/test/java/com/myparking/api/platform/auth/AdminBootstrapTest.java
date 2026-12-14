package com.myparking.api.platform.auth;

import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** As decisões do AdminBootstrap sem banco (T1.3, RN-18). */
class AdminBootstrapTest {

    private static final String STRONG = "Cavalo Bateria 7 Grampo!";

    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final PasswordPolicy policy = new PasswordPolicy();

    private AdminBootstrap bootstrap(String email, String password) {
        return new AdminBootstrap(users, policy, encoder, email, password);
    }

    @Test
    void createsTheAdminWithANormalizedEmailAndTheHash() {
        when(encoder.encode(STRONG)).thenReturn("{argon2}hash");
        when(users.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        bootstrap(" Admin@MyParking.Local ", STRONG).run(new DefaultApplicationArguments());

        verify(users).save(org.mockito.ArgumentMatchers.argThat(user -> user.isPlatformAdmin()
                && user.getEmail().equals("admin@myparking.local")
                && user.getPasswordHash().orElseThrow().equals("{argon2}hash")));
    }

    @Test
    void anExistingAdminMakesTheVariablesUnnecessary() {
        when(users.existsByPlatformAdminTrue()).thenReturn(true);

        bootstrap("", "").run(new DefaultApplicationArguments());

        verify(users, never()).save(any());
    }

    @Test
    void withoutAdminAndWithoutEmailTheApiDoesNotStart() {
        assertThatThrownBy(() -> bootstrap("", STRONG).run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ADMIN_EMAIL");
    }

    @Test
    void aWeakPasswordStopsTheStartupWithoutShowingIt() {
        String weak = "admin123";

        assertThatThrownBy(() -> bootstrap("admin@myparking.local", weak).run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ADMIN_PASSWORD não atende")
                .hasMessageContaining(PasswordPolicy.LENGTH)
                .hasMessageNotContaining(weak);
        verify(users, never()).save(any());
    }

    @Test
    void anEmailOfAnotherUserIsNotTurnedIntoAnAdmin() {
        when(users.existsByEmail("gestor@empresa.com")).thenReturn(true);

        assertThatThrownBy(() -> bootstrap("gestor@empresa.com", STRONG).run(new DefaultApplicationArguments()))
                .hasMessageContaining("não é Admin");
        verify(users, never()).save(any());
    }
}
