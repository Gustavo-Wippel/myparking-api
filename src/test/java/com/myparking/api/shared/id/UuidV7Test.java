package com.myparking.api.shared.id;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** O formato do UUID v7 (RFC 9562, 5.7). */
class UuidV7Test {

    @Test
    void hasVersion7AndTheRfcVariant() {
        UUID id = UuidV7.next();

        assertThat(id.version()).isEqualTo(7);
        assertThat(id.variant()).isEqualTo(2); // os bits "10" da RFC
    }

    @Test
    void startsWithTheMillisecondsOfTheClock() {
        Instant now = Instant.parse("2026-12-14T12:00:00.123Z");

        UUID id = UuidV7.next(Clock.fixed(now, ZoneOffset.UTC));

        assertThat(id.getMostSignificantBits() >>> 16).isEqualTo(now.toEpochMilli());
    }

    @Test
    void laterIdsSortAfterEarlierOnes() {
        UUID earlier = UuidV7.next(Clock.fixed(Instant.parse("2026-12-14T12:00:00Z"), ZoneOffset.UTC));
        UUID later = UuidV7.next(Clock.fixed(Instant.parse("2026-12-14T12:00:00.001Z"), ZoneOffset.UTC));

        // A comparação em texto é a mesma do Postgres para o tipo uuid (byte a byte).
        assertThat(later.toString()).isGreaterThan(earlier.toString());
    }

    @Test
    void idsInTheSameMillisecondAreStillDifferent() {
        Clock fixed = Clock.fixed(Instant.parse("2026-12-14T12:00:00Z"), ZoneOffset.UTC);
        Set<UUID> ids = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            ids.add(UuidV7.next(fixed));
        }
        assertThat(ids).hasSize(10_000);
    }
}
