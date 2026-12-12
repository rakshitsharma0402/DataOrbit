package io.github.rakshitsharma0402.dataorbit.execution.infrastructure;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.rakshitsharma0402.dataorbit.execution.api.MaintenanceTasks;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskRunReport;

/**
 * Runs the v2 maintenance tasks on one background thread at a fixed delay. The first pass blocks the
 * tasks a previous run left running. A failed pass is logged and the next one runs as usual; nothing
 * is lost, because every task is durable.
 */
public final class MaintenanceTaskScheduler implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(MaintenanceTaskScheduler.class);

    private final MaintenanceTasks tasks;
    private final Duration interval;
    private final ScheduledExecutorService scheduler;

    public MaintenanceTaskScheduler(MaintenanceTasks tasks, Duration interval) {
        this.tasks = Objects.requireNonNull(tasks, "tasks");
        this.interval = Objects.requireNonNull(interval, "interval");
        if (interval.isNegative() || interval.isZero()) {
            throw new IllegalArgumentException("the maintenance interval must be positive");
        }
        this.scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "dataorbit-v2-maintenance");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** Blocks abandoned tasks, then starts the passes. */
    public void start() {
        scheduler.execute(() -> {
            try {
                int blocked = tasks.blockAbandoned();
                if (blocked > 0) {
                    LOG.warn("{} maintenance task(s) of a previous run are blocked and wait for review", blocked);
                }
            } catch (RuntimeException e) {
                LOG.error("Could not examine the maintenance tasks of a previous run", e);
            }
        });
        scheduler.scheduleWithFixedDelay(this::runOnce, 0, interval.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void runOnce() {
        try {
            TaskRunReport report = tasks.runDue();
            if (report.total() > 0) {
                LOG.info("v2 maintenance pass: {} completed, {} to retry, {} blocked, {} conflicts",
                        report.completed(), report.retryPending(), report.blocked(), report.conflicts());
            }
        } catch (RuntimeException e) {
            LOG.error("v2 maintenance pass failed; the next pass will run as scheduled", e);
        }
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
