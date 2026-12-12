package io.github.rakshitsharma0402.dataorbit.execution.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionOperations;

import io.github.rakshitsharma0402.dataorbit.execution.api.MaintenanceTask;
import io.github.rakshitsharma0402.dataorbit.execution.api.MaintenanceTasks;
import io.github.rakshitsharma0402.dataorbit.execution.api.NewTask;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskCommands;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskHandler;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskOutcome;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskRunReport;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskType;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ApplicationRunId;

/**
 * Schedules maintenance tasks and runs the due ones with the V1 three-region pattern (specification
 * 02, section 1.5): a short fenced claim, the handler's external work outside any transaction, then a
 * short fenced finalize that also commits the handler's own facts. Every claim and transition must
 * change exactly one row; when it does not, another run got there first and the pass moves on.
 */
public final class DefaultMaintenanceTasks implements TaskCommands, MaintenanceTasks {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultMaintenanceTasks.class);

    /** Tasks claimed per pass; the rest wait for the next pass. */
    static final int BATCH = 100;
    /** After this many attempts a failing task stops retrying and waits for review. */
    static final int MAX_ATTEMPTS = 5;
    private static final Duration FIRST_RETRY = Duration.ofMinutes(1);
    private static final Duration LONGEST_RETRY = Duration.ofHours(1);
    private static final int MAX_REASON = 1000;

    private final TaskRepository repository;
    private final Supplier<List<TaskHandler>> handlerSource;
    private volatile Map<TaskType, TaskHandler> handlers;
    private final ApplicationRunId run;
    private final TransactionOperations transactions;
    private final Clock clock;

    /**
     * @param handlers supplies the task handlers on first use: the domains that register handlers
     *                 also schedule tasks through this object, so they are created after it
     */
    public DefaultMaintenanceTasks(TaskRepository repository, Supplier<List<TaskHandler>> handlers, ApplicationRunId run,
            TransactionOperations transactions, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.handlerSource = Objects.requireNonNull(handlers, "handlers");
        this.run = Objects.requireNonNull(run, "run");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    private Map<TaskType, TaskHandler> handlers() {
        Map<TaskType, TaskHandler> current = handlers;
        if (current == null) {
            Map<TaskType, TaskHandler> byType = new EnumMap<>(TaskType.class);
            for (TaskHandler handler : handlerSource.get()) {
                if (byType.put(handler.type(), handler) != null) {
                    throw new IllegalStateException("two handlers for task type " + handler.type());
                }
            }
            current = Map.copyOf(byType);
            handlers = current;
        }
        return current;
    }

    @Override
    public UUID schedule(NewTask task) {
        Objects.requireNonNull(task, "task");
        UUID taskId = UUID.randomUUID();
        if (!repository.insert(taskId, task, clock.instant())) {
            throw new IllegalStateException("an open " + task.type() + " task already exists for this subject");
        }
        return taskId;
    }

    @Override
    public Optional<MaintenanceTask> latest(UUID subjectId, TaskType type) {
        return repository.latest(subjectId, type);
    }

    @Override
    public int blockAbandoned() {
        Integer blocked = transactions.execute(status -> repository.blockAbandoned(run,
                "The application run that was working on this task ended; its outcome is unknown.", clock.instant()));
        return blocked == null ? 0 : blocked;
    }

    @Override
    public TaskRunReport runDue() {
        int completed = 0;
        int retryPending = 0;
        int blocked = 0;
        int conflicts = 0;
        for (UUID taskId : repository.due(clock.instant(), BATCH)) {
            switch (runOne(taskId)) {
                case COMPLETED -> completed++;
                case RETRY -> retryPending++;
                case BLOCKED -> blocked++;
                case CONFLICT -> conflicts++;
                case SKIPPED -> { }
            }
        }
        return new TaskRunReport(completed, retryPending, blocked, conflicts);
    }

    private enum Result { COMPLETED, RETRY, BLOCKED, CONFLICT, SKIPPED }

    private Result runOne(UUID taskId) {
        Optional<MaintenanceTask> claimed =
                transactions.execute(status -> repository.claim(taskId, run, clock.instant()));
        if (claimed == null || claimed.isEmpty()) {
            return Result.SKIPPED; // no longer due, or another run claimed it
        }
        MaintenanceTask task = claimed.get();
        TaskHandler handler = handlers().get(task.type());
        TaskOutcome outcome;
        if (handler == null) {
            outcome = TaskOutcome.blocked("No handler is registered for this task type.");
        } else {
            try {
                outcome = handler.handle(task);
            } catch (RuntimeException e) {
                LOG.warn("Maintenance task {} ({}) failed; it will be retried", task.taskId(), task.type(), e);
                outcome = TaskOutcome.retry("The task failed unexpectedly; it will be retried.");
            }
        }
        return finish(task, outcome);
    }

    private Result finish(MaintenanceTask task, TaskOutcome outcome) {
        Instant now = clock.instant();
        Boolean changed;
        Result result;
        switch (outcome) {
            case TaskOutcome.Completed(Runnable finalizer) -> {
                result = Result.COMPLETED;
                changed = transactions.execute(status -> {
                    if (!repository.complete(task.taskId(), run, now)) {
                        return false;
                    }
                    finalizer.run();
                    return true;
                });
            }
            case TaskOutcome.Retry(String reason) when task.attemptCount() >= MAX_ATTEMPTS -> {
                result = Result.BLOCKED;
                String text = truncate("Stopped after " + task.attemptCount() + " attempts: " + reason);
                changed = transactions.execute(status -> repository.block(task.taskId(), run, text, now));
            }
            case TaskOutcome.Retry(String reason) -> {
                result = Result.RETRY;
                Instant due = now.plus(backoff(task.attemptCount()));
                changed = transactions.execute(status -> repository.retry(task.taskId(), run, truncate(reason), due, now));
            }
            case TaskOutcome.Blocked(String reason) -> {
                result = Result.BLOCKED;
                changed = transactions.execute(status -> repository.block(task.taskId(), run, truncate(reason), now));
            }
        }
        if (!Boolean.TRUE.equals(changed)) {
            LOG.warn("Maintenance task {} changed while it ran; its outcome was not recorded", task.taskId());
            return Result.CONFLICT;
        }
        if (result == Result.BLOCKED) {
            LOG.warn("Maintenance task {} ({}) is blocked and waits for review", task.taskId(), task.type());
        }
        return result;
    }

    /** 1, 2, 4, 8 ... minutes, at most one hour. */
    static Duration backoff(int attempts) {
        int doublings = Math.max(0, Math.min(attempts - 1, 10));
        Duration delay = FIRST_RETRY.multipliedBy(1L << doublings);
        return delay.compareTo(LONGEST_RETRY) > 0 ? LONGEST_RETRY : delay;
    }

    private static String truncate(String reason) {
        return reason.length() <= MAX_REASON ? reason : reason.substring(0, MAX_REASON);
    }
}
