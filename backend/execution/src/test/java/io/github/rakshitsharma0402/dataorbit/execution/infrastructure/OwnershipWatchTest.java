package io.github.rakshitsharma0402.dataorbit.execution.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

/** The watch's own behaviour, with a fake lock check and a short interval. */
class OwnershipWatchTest {

    @Test
    void checksOnItsOwnAndShutsDownOnceWhenTheLockIsLost() throws Exception {
        AtomicBoolean held = new AtomicBoolean(true);
        AtomicInteger checks = new AtomicInteger();
        AtomicInteger shutdowns = new AtomicInteger();
        CountDownLatch shutDown = new CountDownLatch(1);

        try (OwnershipWatch watch = new OwnershipWatch(() -> {
                    checks.incrementAndGet();
                    return held.get();
                }, () -> {
                    shutdowns.incrementAndGet();
                    shutDown.countDown();
                }, Duration.ofMillis(20))) {
            Thread.sleep(100);
            assertThat(checks).hasValueGreaterThan(1);
            assertThat(shutdowns).hasValue(0);

            held.set(false);

            assertThat(shutDown.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(watch.lost()).isTrue();
            assertThat(watch.check()).isFalse();
            Thread.sleep(100);
            assertThat(shutdowns).hasValue(1);
        }
    }

    @Test
    void aFailingCheckCountsAsLost() {
        AtomicInteger shutdowns = new AtomicInteger();
        try (OwnershipWatch watch = new OwnershipWatch(() -> {
            throw new IllegalStateException("connection gone");
        }, shutdowns::incrementAndGet, Duration.ofHours(1))) {
            assertThat(watch.check()).isFalse();
            assertThat(shutdowns).hasValue(1);
        }
    }

    @Test
    void theProductionIntervalIsFiveSeconds() {
        assertThat(OwnershipWatch.INTERVAL).isEqualTo(Duration.ofSeconds(5));
    }
}
