package io.github.rakshitsharma0402.dataorbit.identity.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

class RateLimitWindowTest {

    private static final Instant NOW = Instant.parse("2026-12-12T12:00:00Z");
    private static final Duration WINDOW = Duration.ofMinutes(15);

    @Test
    void fewerFailuresThanTheLimitNeedNoWait() {
        assertThat(IdentityService.waitFor(List.of(NOW.minusSeconds(10)), 2, WINDOW, NOW)).isEmpty();
    }

    @Test
    void theWaitLastsUntilEnoughFailuresLeaveTheWindow() {
        List<Instant> failures = List.of(NOW.minusSeconds(600), NOW.minusSeconds(300), NOW.minusSeconds(60));

        // Limit 3: the oldest failure leaves the window in 900 - 600 = 300 s.
        assertThat(IdentityService.waitFor(failures, 3, WINDOW, NOW)).contains(Duration.ofSeconds(300));
        // Limit 2: two must leave; the second oldest leaves in 900 - 300 = 600 s.
        assertThat(IdentityService.waitFor(failures, 2, WINDOW, NOW)).contains(Duration.ofSeconds(600));
    }

    @Test
    void theWaitIsAtLeastOneSecond() {
        List<Instant> failures = List.of(NOW.minus(WINDOW).plusMillis(10));
        assertThat(IdentityService.waitFor(failures, 1, WINDOW, NOW)).contains(Duration.ofSeconds(1));
    }
}
