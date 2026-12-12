package io.github.rakshitsharma0402.dataorbit.kernel.infrastructure;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.rakshitsharma0402.dataorbit.kernel.api.IdempotencyStore;

/**
 * One background thread for the kernel's own work: it runs the {@link OutboxRelay} every
 * {@code pollInterval} and right after a commit that published events ({@link #wake()}), and once an
 * hour removes published outbox rows past their retention and expired idempotency responses
 * (specification 05, sections 2.5 and 5.3).
 *
 * <p>A failed run is logged and retried on the next one; the thread never dies on an exception.
 */
public final class PlatformWorker implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(PlatformWorker.class);
    private static final Duration HOUSEKEEPING_INTERVAL = Duration.ofHours(1);

    private final OutboxRelay relay;
    private final IdempotencyStore idempotency;
    private final Duration pollInterval;
    private final Duration outboxRetention;
    private final Clock clock;
    private final ScheduledExecutorService executor;
    private final AtomicBoolean wakePending = new AtomicBoolean();
    private volatile boolean started;

    public PlatformWorker(OutboxRelay relay, IdempotencyStore idempotency, Duration pollInterval, Duration outboxRetention,
            Clock clock) {
        this.relay = Objects.requireNonNull(relay, "relay");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.pollInterval = requirePositive(pollInterval, "pollInterval");
        this.outboxRetention = requirePositive(outboxRetention, "outboxRetention");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.executor = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform()
                .name("dataorbit-platform-worker").daemon(true).factory());
    }

    /** Starts the schedule. */
    public synchronized void start() {
        if (started) {
            return;
        }
        started = true;
        executor.scheduleWithFixedDelay(this::relayQuietly, 0, pollInterval.toMillis(), TimeUnit.MILLISECONDS);
        executor.scheduleWithFixedDelay(this::housekeepingQuietly, HOUSEKEEPING_INTERVAL.toMillis(),
                HOUSEKEEPING_INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** Asks for a relay run now; repeated calls before it runs collapse into one. */
    public void wake() {
        if (started && wakePending.compareAndSet(false, true)) {
            try {
                executor.execute(() -> {
                    wakePending.set(false);
                    relayQuietly();
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                wakePending.set(false); // shutting down
            }
        }
    }

    /** Runs the housekeeping once, now, on the caller's thread (for maintenance and tests). */
    public void housekeeping() {
        Instant now = clock.instant();
        int outbox = relay.removePublishedBefore(outboxRetention);
        int keys = idempotency.removeExpired(now);
        if (outbox > 0 || keys > 0) {
            LOG.debug("Removed {} published outbox rows and {} expired idempotency responses", outbox, keys);
        }
    }

    private void relayQuietly() {
        try {
            relay.deliverPending();
        } catch (RuntimeException e) {
            LOG.warn("Outbox relay run failed; it runs again shortly", e);
        }
    }

    private void housekeepingQuietly() {
        try {
            housekeeping();
        } catch (RuntimeException e) {
            LOG.warn("Platform housekeeping failed; it runs again in an hour", e);
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
        try {
            executor.awaitTermination(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static Duration requirePositive(Duration value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
