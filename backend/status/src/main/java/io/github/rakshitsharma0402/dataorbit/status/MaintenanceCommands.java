package io.github.rakshitsharma0402.dataorbit.status;

import java.time.Instant;
import java.util.List;

/**
 * Durable maintenance-task commands (handbook chapters 13 and 18). Claims are atomic and fenced by
 * run owner: concurrent runners never hold the same task. Every outcome is conditional on the task
 * still being RUNNING under the claiming run, commits with its processing event, and otherwise
 * changes nothing and throws {@link MaintenanceConflictException}.
 *
 * <p>Nothing here removes bytes. A task's outcome is recorded only after Storage has acted and
 * reported what it found.
 */
public interface MaintenanceCommands {

    /** The most safe-error characters a task records (the schema's limit). */
    int MAX_LAST_ERROR_LENGTH = 1000;

    /**
     * Takes over tasks left RUNNING by earlier runs. They stay RUNNING, now owned by {@code owner},
     * and are returned with {@code resumed} set: their removal may already have happened, so they
     * must be finished from storage evidence, never simply repeated.
     */
    List<MaintenanceTask> reclaimInterrupted(ApplicationRunId owner, Instant now);

    /**
     * Claims up to {@code limit} PENDING or RETRY_PENDING tasks due at or before {@code now}, oldest
     * due first: each becomes RUNNING under {@code owner} with one more attempt.
     */
    List<MaintenanceTask> claimDue(ApplicationRunId owner, Instant now, int limit);

    /** RUNNING → COMPLETED for a staging cleanup whose staged source is now absent. */
    void completeStagingCleanup(MaintenanceTask task, Instant now);

    /**
     * RUNNING → COMPLETED for a quarantine expiry, and the dataset QUARANTINED → EXPIRED in the same
     * transaction. Applies only if the dataset's quarantine object and SHA-256 are still the task's
     * target and its persisted expiry is at or before {@code now} (MNT-01).
     */
    void completeQuarantineExpiry(MaintenanceTask task, Instant now);

    /** RUNNING → RETRY_PENDING, due again at {@code dueAt}, with a safe error. */
    void retryLater(MaintenanceTask task, String safeError, Instant dueAt, Instant now);

    /**
     * RUNNING → BLOCKED with a safe error: the evidence is ambiguous or refused, so nothing more is
     * done automatically and every object is kept.
     */
    void block(MaintenanceTask task, String safeError, Instant now);
}
