package io.github.rakshitsharma0402.dataorbit.status;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A maintenance task claimed by this run: RUNNING and owned by {@code owner}. It names the exact
 * object it is authorized to act on and the SHA-256 that object must have (handbook chapter 13).
 *
 * @param taskId the task
 * @param datasetId its dataset
 * @param type what the task does
 * @param owner the run that holds the claim
 * @param target the object to remove: the staged source, or the quarantine object
 * @param expectedSha256 the SHA-256 the target and its retained copy must have
 * @param attemptCount how many times the task has been claimed, including this claim
 * @param retained the dataset's retained or quarantine copy, which staging cleanup verifies before
 *     removing anything; {@code null} if the dataset has none
 * @param quarantineExpiresAt the dataset's persisted quarantine expiry, or {@code null}
 * @param stagingCleanupOpen whether the dataset still has an open staging-cleanup task
 * @param resumed whether this claim took over a task left RUNNING by an earlier run, so its
 *     removal may already have happened
 */
public record MaintenanceTask(
        UUID taskId,
        UUID datasetId,
        MaintenanceTaskType type,
        ApplicationRunId owner,
        ObjectLocation target,
        String expectedSha256,
        int attemptCount,
        ObjectLocation retained,
        Instant quarantineExpiresAt,
        boolean stagingCleanupOpen,
        boolean resumed) {

    public MaintenanceTask {
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(expectedSha256, "expectedSha256");
        if (attemptCount < 1) {
            throw new IllegalArgumentException("a claimed task has at least one attempt");
        }
    }
}
