package com.myparking.api.shared.security;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** O tempo mínimo de resposta (T2.4, RN-05). */
class MinimumResponseTimeTest {

    private final MinimumResponseTime minimum = new MinimumResponseTime(Duration.ofMillis(100));

    @Test
    void aFastActionWaitsUntilTheMinimum() {
        long start = System.nanoTime();

        String result = minimum.apply(() -> "ok");

        assertThat(result).isEqualTo("ok");
        assertThat(elapsedMillis(start)).isGreaterThanOrEqualTo(100);
    }

    @Test
    void anErrorAlsoWaitsUntilTheMinimum() {
        long start = System.nanoTime();

        assertThatThrownBy(() -> minimum.apply(() -> {
            throw new IllegalStateException("falhou rápido");
        })).hasMessage("falhou rápido");
        assertThat(elapsedMillis(start)).isGreaterThanOrEqualTo(100);
    }

    @Test
    void aSlowActionIsNotDelayedFurther() {
        long start = System.nanoTime();

        minimum.apply(() -> sleep(150));

        assertThat(elapsedMillis(start)).isBetween(150L, 240L);
    }

    private static long elapsedMillis(long start) {
        return Duration.ofNanos(System.nanoTime() - start).toMillis();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
