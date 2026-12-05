package io.github.rakshitsharma0402.dataorbit.workflow;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.MaintenanceCommands;
import io.github.rakshitsharma0402.dataorbit.status.MaintenanceConflictException;
import io.github.rakshitsharma0402.dataorbit.status.MaintenanceTask;
import io.github.rakshitsharma0402.dataorbit.status.ObjectLocation;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectEvidence;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRemovalRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingCleanupRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;

/**
 * The maintenance runner (handbook chapters 13 and 18). Each task is claimed in its own short
 * transaction, acted on through Storage with no transaction open, then recorded.
 *
 * <ul>
 *   <li><b>Staging cleanup</b>: {@code cleanupStaging} itself verifies, on every call, that the
 *       retained copy exists with the expected SHA-256 and that the staged bytes match, so a repeat
 *       after a crash is safe.
 *   <li><b>Quarantine expiry</b> runs only at or after the persisted expiry, and only after the
 *       dataset's staging cleanup has finished. It inspects the quarantine object first: a finalized
 *       object with the expected SHA-256 is removed; an absent one is accepted as already removed only
 *       if an earlier run left this task RUNNING, which is the recorded intent to remove it (MNT-02).
 * </ul>
 *
 * <p>A refusal or ambiguous evidence BLOCKS the task and keeps every object. A transient failure is
 * retried later with a growing delay, and blocked after {@link #MAX_ATTEMPTS}. Safety is never
 * inferred from file age: the only time that matters is the persisted expiry.
 */
public final class DefaultMaintenanceService implements MaintenanceService {

    /** Tasks claimed per batch. */
    static final int BATCH_SIZE = 20;

    /** Claims after which a task that keeps failing transiently is blocked for review. */
    static final int MAX_ATTEMPTS = 5;

    /** How long an expiry waits for its dataset's staging cleanup to finish. */
    static final Duration WAIT_FOR_STAGING_CLEANUP = Duration.ofMinutes(1);

    static final String CLEANUP_REFUSED =
            "Staging cleanup was refused because the retained copy or staged file did not match. All files were kept.";
    static final String EXPIRY_OBJECT_MISSING =
            "The quarantine object is missing, but nothing recorded its removal. The dataset was not marked expired.";
    static final String EXPIRY_OBJECT_UNCLEAR =
            "The quarantine object is not the authorized file, or could not be read. It was kept.";
    static final String EXPIRY_NOT_DUE = "The quarantine object is not due to expire yet.";
    static final String WAITING_FOR_STAGING_CLEANUP = "Waiting for the dataset's staging cleanup to finish first.";
    static final String TRANSIENT_FAILURE = "Storage could not complete the task. It will be retried.";
    static final String GAVE_UP = "Storage kept failing for this task. It needs review; all files were kept.";

    private static final Logger LOG = System.getLogger(DefaultMaintenanceService.class.getName());

    /** Refusals that mean the evidence does not authorize the removal: block, never retry blindly. */
    private static final Set<StorageFailure> REFUSALS = Set.of(
            StorageFailure.CHECKSUM_MISMATCH, StorageFailure.OBJECT_KEY_REJECTED, StorageFailure.OBJECT_NOT_FOUND);

    private final MaintenanceCommands tasks;
    private final StorageService storage;
    private final ApplicationRunId runId;
    private final Clock clock;

    public DefaultMaintenanceService(MaintenanceCommands tasks, StorageService storage, ApplicationRunId runId, Clock clock) {
        this.tasks = Objects.requireNonNull(tasks, "tasks");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.runId = Objects.requireNonNull(runId, "runId");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public synchronized MaintenanceReport runDue() {
        Counter counter = new Counter();
        tasks.reclaimInterrupted(runId, clock.instant()).forEach(task -> run(task, counter));
        List<MaintenanceTask> batch;
        do {
            batch = tasks.claimDue(runId, clock.instant(), BATCH_SIZE);
            batch.forEach(task -> run(task, counter));
        } while (batch.size() == BATCH_SIZE);
        return counter.report();
    }

    private void run(MaintenanceTask task, Counter counter) {
        try {
            switch (task.type()) {
                case STAGING_CLEANUP -> cleanStaging(task, counter);
                case QUARANTINE_EXPIRY -> expire(task, counter);
            }
        } catch (MaintenanceConflictException conflict) {
            LOG.log(Level.WARNING, "Maintenance task " + task.taskId() + " could not record its outcome: its claim"
                    + " or dataset changed. Nothing more was done.");
            counter.conflicts++;
        }
    }

    private void cleanStaging(MaintenanceTask task, Counter counter) {
        if (task.retained() == null) {
            block(task, CLEANUP_REFUSED, counter, null);
            return;
        }
        try {
            storage.cleanupStaging(new StagingCleanupRequest(
                    task.datasetId(), reference(task.target()), reference(task.retained()), task.expectedSha256()));
        } catch (IOException failure) {
            failed(task, failure, CLEANUP_REFUSED, counter);
            return;
        }
        tasks.completeStagingCleanup(task, clock.instant());
        counter.completed++;
    }

    private void expire(MaintenanceTask task, Counter counter) {
        Instant now = clock.instant();
        if (task.quarantineExpiresAt() == null || now.isBefore(task.quarantineExpiresAt())) {
            // Never early: wait for the persisted expiry itself (MNT-01).
            Instant due = task.quarantineExpiresAt() == null ? now.plus(WAIT_FOR_STAGING_CLEANUP) : task.quarantineExpiresAt();
            tasks.retryLater(task, EXPIRY_NOT_DUE, due, now);
            counter.retryPending++;
            return;
        }
        if (task.stagingCleanupOpen()) {
            tasks.retryLater(task, WAITING_FOR_STAGING_CLEANUP, now.plus(WAIT_FOR_STAGING_CLEANUP), now);
            counter.retryPending++;
            return;
        }
        StorageReference target = reference(task.target());
        ObjectEvidence evidence;
        try {
            evidence = evidence(task, target);
        } catch (IOException failure) {
            failed(task, failure, EXPIRY_OBJECT_UNCLEAR, counter);
            return;
        }
        switch (evidence.condition()) {
            case FINALIZED -> {
                if (!task.expectedSha256().equals(evidence.observedSha256())) {
                    block(task, EXPIRY_OBJECT_UNCLEAR, counter, null);
                    return;
                }
                try {
                    storage.removeQuarantinedObject(
                            new QuarantineRemovalRequest(task.datasetId(), target, task.expectedSha256()));
                } catch (IOException failure) {
                    failed(task, failure, EXPIRY_OBJECT_UNCLEAR, counter);
                    return;
                }
            }
            case MISSING -> {
                if (!task.resumed()) {
                    // Gone without a recorded intent to remove it: never relabel an unexplained loss.
                    block(task, EXPIRY_OBJECT_MISSING, counter, null);
                    return;
                }
                // An earlier run held this task RUNNING, its recorded intent to remove exactly this
                // object; the object is gone, so that removal happened (MNT-02).
            }
            default -> {
                block(task, EXPIRY_OBJECT_UNCLEAR, counter, null);
                return;
            }
        }
        tasks.completeQuarantineExpiry(task, clock.instant());
        counter.completed++;
    }

    /** The inspection evidence for exactly the task's target. */
    private ObjectEvidence evidence(MaintenanceTask task, StorageReference target) throws IOException {
        Optional<ObjectEvidence> found = storage.inspect(new StorageInspectionRequest(task.datasetId(), List.of(target)))
                .objects().stream()
                .filter(object -> object.reference().equals(target))
                .findFirst();
        return found.orElseThrow(() -> new IOException("inspection did not report the expected object"));
    }

    /** A refusal blocks; anything else is retried with a growing delay, then blocked. */
    private void failed(MaintenanceTask task, IOException failure, String refusalText, Counter counter) {
        if (failure instanceof StorageException refusal && REFUSALS.contains(refusal.failure())) {
            block(task, refusalText, counter, failure);
            return;
        }
        if (task.attemptCount() >= MAX_ATTEMPTS) {
            block(task, GAVE_UP, counter, failure);
            return;
        }
        LOG.log(Level.WARNING, "Maintenance task " + task.taskId() + " failed and will be retried", failure);
        Instant now = clock.instant();
        tasks.retryLater(task, TRANSIENT_FAILURE, now.plus(retryDelay(task.attemptCount())), now);
        counter.retryPending++;
    }

    private void block(MaintenanceTask task, String safeError, Counter counter, Exception cause) {
        LOG.log(Level.WARNING, "Maintenance task " + task.taskId() + " of dataset " + task.datasetId()
                + " is blocked for review; every object was kept", cause);
        tasks.block(task, safeError, clock.instant());
        counter.blocked++;
    }

    /** 1, 2, 4, 8 … minutes after attempt 1, 2, 3, 4 …, at most an hour. */
    static Duration retryDelay(int attemptCount) {
        int exponent = Math.min(Math.max(attemptCount - 1, 0), 6);
        Duration delay = Duration.ofMinutes(1L << exponent);
        return delay.compareTo(Duration.ofHours(1)) > 0 ? Duration.ofHours(1) : delay;
    }

    private static StorageReference reference(ObjectLocation location) {
        return new StorageReference(location.provider(), location.objectKey());
    }

    private static final class Counter {
        int completed;
        int retryPending;
        int blocked;
        int conflicts;

        MaintenanceReport report() {
            return new MaintenanceReport(completed, retryPending, blocked, conflicts);
        }
    }
}
