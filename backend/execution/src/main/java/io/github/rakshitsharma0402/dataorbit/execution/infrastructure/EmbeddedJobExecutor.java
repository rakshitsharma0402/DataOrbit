package io.github.rakshitsharma0402.dataorbit.execution.infrastructure;

import io.github.rakshitsharma0402.dataorbit.execution.application.JobEngine;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobRepository.Claimed;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The embedded executor's threads (book section 3.5): one dispatcher that reconciles at start, then
 * requeues due retries, watches deadlines and claims queued jobs while a concurrency slot is free,
 * and a fixed pool of workers that run the claimed attempts. Creating a job wakes the dispatcher; it
 * also looks every {@code pollInterval}.
 */
public final class EmbeddedJobExecutor implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(EmbeddedJobExecutor.class);
    private static final Duration SHUTDOWN_GRACE = Duration.ofSeconds(10);

    private final JobEngine engine;
    private final Duration pollInterval;
    private final Semaphore slots;
    private final ScheduledExecutorService dispatcher;
    private final ExecutorService workers;
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean pending = new AtomicBoolean();

    public EmbeddedJobExecutor(JobEngine engine, int concurrency, Duration pollInterval) {
        this.engine = Objects.requireNonNull(engine, "engine");
        this.pollInterval = Objects.requireNonNull(pollInterval, "pollInterval");
        this.slots = new Semaphore(concurrency);
        this.dispatcher = Executors.newSingleThreadScheduledExecutor(task -> daemon(task, "dataorbit-job-dispatcher"));
        AtomicInteger number = new AtomicInteger();
        this.workers = Executors.newFixedThreadPool(concurrency,
                task -> daemon(task, "dataorbit-job-worker-" + number.incrementAndGet()));
    }

    private static Thread daemon(Runnable task, String name) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        return thread;
    }

    /** Reconciles the attempts of runs that are gone, then starts dispatching. */
    public void start() {
        if (!started.compareAndSet(false, true)) {
            return;
        }
        dispatcher.execute(() -> {
            try {
                int reconciled = engine.reconcileOrphans();
                if (reconciled > 0) {
                    LOG.warn("Reconciled {} job(s) that a previous run left running", reconciled);
                }
            } catch (RuntimeException e) {
                LOG.error("Startup reconciliation of jobs failed; the affected jobs stay as they are", e);
            }
        });
        dispatcher.scheduleWithFixedDelay(this::tick, 0, pollInterval.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** Asks the dispatcher to look for work now. */
    public void wake() {
        if (started.get() && pending.compareAndSet(false, true)) {
            try {
                dispatcher.execute(() -> {
                    pending.set(false);
                    tick();
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                pending.set(false);
            }
        }
    }

    private void tick() {
        try {
            engine.expireDeadlines();
            engine.requeueDue();
            while (slots.tryAcquire()) {
                Optional<Claimed> claimed;
                try {
                    claimed = engine.claimNext();
                } catch (RuntimeException e) {
                    slots.release();
                    throw e;
                }
                if (claimed.isEmpty()) {
                    slots.release();
                    return;
                }
                workers.execute(() -> {
                    try {
                        engine.execute(claimed.get());
                    } finally {
                        slots.release();
                        wake();
                    }
                });
            }
        } catch (RuntimeException e) {
            LOG.error("A dispatch pass of the job executor failed; the next pass runs as scheduled", e);
        }
    }

    /**
     * Asks running attempts to stop at their next safe point and waits briefly. Attempts still
     * running when the process ends are reconciled at the next start.
     */
    @Override
    public void close() {
        dispatcher.shutdownNow();
        engine.stopAll();
        workers.shutdown();
        try {
            if (!workers.awaitTermination(SHUTDOWN_GRACE.toMillis(), TimeUnit.MILLISECONDS)) {
                workers.shutdownNow();
            }
        } catch (InterruptedException e) {
            workers.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
