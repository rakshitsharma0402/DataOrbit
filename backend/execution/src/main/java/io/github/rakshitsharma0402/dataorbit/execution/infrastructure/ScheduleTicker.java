package io.github.rakshitsharma0402.dataorbit.execution.infrastructure;

import io.github.rakshitsharma0402.dataorbit.execution.application.ScheduleService;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Fires due schedules on one background thread at a fixed delay. The first pass runs at start, so a
 * slot missed while the application was stopped fires once, right after startup.
 */
public final class ScheduleTicker implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ScheduleTicker.class);

    private final ScheduleService schedules;
    private final Duration interval;
    private final ScheduledExecutorService executor;

    public ScheduleTicker(ScheduleService schedules, Duration interval) {
        this.schedules = Objects.requireNonNull(schedules, "schedules");
        this.interval = Objects.requireNonNull(interval, "interval");
        if (interval.isNegative() || interval.isZero()) {
            throw new IllegalArgumentException("the schedule interval must be positive");
        }
        this.executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "dataorbit-v2-schedules");
            thread.setDaemon(true);
            return thread;
        });
    }

    public void start() {
        executor.scheduleWithFixedDelay(this::runOnce, 0, interval.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void runOnce() {
        try {
            schedules.fireDue();
        } catch (RuntimeException e) {
            LOG.error("Firing schedules failed; the next pass will try again", e);
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
