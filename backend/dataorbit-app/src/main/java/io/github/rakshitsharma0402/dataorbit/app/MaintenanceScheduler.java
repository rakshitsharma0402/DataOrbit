package io.github.rakshitsharma0402.dataorbit.app;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.rakshitsharma0402.dataorbit.workflow.MaintenanceReport;
import io.github.rakshitsharma0402.dataorbit.workflow.MaintenanceService;

/**
 * Runs maintenance on one background thread at a fixed delay, starting once the application is
 * ready, after runtime ownership is held (ADR-0002). A failed pass is logged and the next one runs
 * as usual; nothing is lost, because every task is durable.
 */
final class MaintenanceScheduler implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(MaintenanceScheduler.class);

    private final MaintenanceService maintenance;
    private final Duration interval;
    private final ScheduledExecutorService scheduler;

    MaintenanceScheduler(MaintenanceService maintenance, Duration interval) {
        this.maintenance = Objects.requireNonNull(maintenance, "maintenance");
        this.interval = Objects.requireNonNull(interval, "interval");
        if (interval.isNegative() || interval.isZero()) {
            throw new IllegalArgumentException("the maintenance interval must be positive");
        }
        this.scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "dataorbit-maintenance");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** Starts the first pass now and the next ones at the fixed delay. */
    void start() {
        scheduler.scheduleWithFixedDelay(this::runOnce, 0, interval.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void runOnce() {
        try {
            MaintenanceReport report = maintenance.runDue();
            if (report.total() > 0) {
                LOG.info("Maintenance pass: {} completed, {} to retry, {} blocked, {} conflicts",
                        report.completed(), report.retryPending(), report.blocked(), report.conflicts());
            }
        } catch (RuntimeException e) {
            LOG.error("Maintenance pass failed; the next pass will run as scheduled", e);
        }
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
