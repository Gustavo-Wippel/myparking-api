package com.myparking.api.platform.auth;

import com.myparking.api.platform.auth.Session.RevokeReason;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** As regras da Sessão (ADR 0011, D12). */
class SessionTest {

    private static final Instant LOGIN = Instant.parse("2026-12-14T12:00:00Z");

    @Test
    void lastsFourHoursFromTheLogin() {
        Session session = Session.platform(UUID.randomUUID(), LOGIN);

        assertThat(session.getExpiresAt()).isEqualTo(Instant.parse("2026-12-14T16:00:00Z"));
        assertThat(session.isActiveAt(Instant.parse("2026-12-14T15:59:59Z"))).isTrue();
        assertThat(session.isActiveAt(Instant.parse("2026-12-14T16:00:00Z"))).isFalse();
    }

    @Test
    void aRevokedSessionIsNoLongerActiveAndKeepsTheFirstReason() {
        Session session = Session.platform(UUID.randomUUID(), LOGIN);

        session.revoke(RevokeReason.LOGOUT, LOGIN.plusSeconds(60));
        session.revoke(RevokeReason.PASSWORD_CHANGED, LOGIN.plusSeconds(120));

        assertThat(session.isActiveAt(LOGIN.plusSeconds(61))).isFalse();
        assertThat(session.getRevokeReason()).contains(RevokeReason.LOGOUT);
    }

    @Test
    void thePlatformSessionHasNoTenant() {
        assertThat(Session.platform(UUID.randomUUID(), LOGIN).getTenantId()).isEmpty();
        UUID tenant = UUID.randomUUID();
        assertThat(Session.inTenant(UUID.randomUUID(), tenant, LOGIN).getTenantId()).contains(tenant);
    }
}
