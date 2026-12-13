package io.github.rakshitsharma0402.dataorbit.execution.infrastructure;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Checks, at a fixed interval, that this process still holds its ownership lock (ADR-0002).
 *
 * <p>If the lock session is gone, PostgreSQL has released the lock and another backend may already
 * own the database, so this one must stop accepting work. The first failed check logs an error and
 * runs the shutdown action once. This checks our own lock; it never guesses whether another
 * process is alive.
 */
public final class OwnershipWatch implements AutoCloseable {

    /** How often the lock is checked. */
    public static final Duration INTERVAL = Duration.ofSeconds(5);

    private static final Logger LOG = LoggerFactory.getLogger(OwnershipWatch.class);

    private final BooleanSupplier stillHeld;
    private final Runnable onLost;
    private final AtomicBoolean lost = new AtomicBoolean();
    private final ScheduledExecutorService scheduler;

    public OwnershipWatch(BooleanSupplier stillHeld, Runnable onLost, Duration interval) {
        this.stillHeld = Objects.requireNonNull(stillHeld, "stillHeld");
        this.onLost = Objects.requireNonNull(onLost, "onLost");
        this.scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "dataorbit-ownership-watch");
            thread.setDaemon(true);
            return thread;
        });
        long millis = interval.toMillis();
        scheduler.scheduleWithFixedDelay(this::check, millis, millis, TimeUnit.MILLISECONDS);
    }

    /**
     * Checks the lock once.
     *
     * @return whether it is still held; once it has been found lost, always {@code false}
     */
    public boolean check() {
        if (lost.get()) {
            return false;
        }
        boolean held;
        try {
            held = stillHeld.getAsBoolean();
        } catch (RuntimeException e) {
            held = false;
        }
        if (held) {
            return true;
        }
        if (lost.compareAndSet(false, true)) {
            LOG.error("DataOrbit lost its runtime ownership lock on the database. It stops accepting work"
                    + " and shuts down, because another backend may now own the database (ADR-0002).");
            scheduler.shutdown();
            onLost.run();
        }
        return false;
    }

    /** Whether the lock has been found lost. */
    public boolean lost() {
        return lost.get();
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
