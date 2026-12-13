package io.github.rakshitsharma0402.dataorbit.execution.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Specification 04, section 5.2: 30 s × 2^(n−2) before attempt n, at most 15 minutes, no jitter. */
class BackoffTest {

    @Test
    void doublesFromThirtySecondsUpToFifteenMinutes() {
        assertThat(JobEngine.backoff(2)).isEqualTo(Duration.ofSeconds(30));
        assertThat(JobEngine.backoff(3)).isEqualTo(Duration.ofSeconds(60));
        assertThat(JobEngine.backoff(4)).isEqualTo(Duration.ofSeconds(120));
        assertThat(JobEngine.backoff(6)).isEqualTo(Duration.ofSeconds(480));
        assertThat(JobEngine.backoff(7)).isEqualTo(Duration.ofMinutes(15));
        assertThat(JobEngine.backoff(50)).isEqualTo(Duration.ofMinutes(15));
    }
}
