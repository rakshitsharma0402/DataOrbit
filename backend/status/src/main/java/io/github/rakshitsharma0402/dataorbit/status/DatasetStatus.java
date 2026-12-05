package io.github.rakshitsharma0402.dataorbit.status;

import java.util.Objects;
import java.util.UUID;

/**
 * A dataset's current committed status, for polling (handbook chapter 12). Read from stored state,
 * never rebuilt by replaying events.
 *
 * @param datasetId the dataset
 * @param uploadState the upload state
 * @param disposition the dataset disposition
 * @param jobId the latest job, or {@code null} if none has been claimed
 * @param jobState the latest job's state, or {@code null}
 * @param storageTier the tier, only while STORED, otherwise {@code null}
 * @param currentStep a short, fixed description of where processing stands, or {@code null} before
 *     the first job
 * @param lastError a fixed, safe explanation of the latest operational problem, or {@code null}
 * @param cleanupPending whether a staging-cleanup task is still open
 */
public record DatasetStatus(
        UUID datasetId,
        UploadState uploadState,
        Disposition disposition,
        UUID jobId,
        JobState jobState,
        RetentionTier storageTier,
        String currentStep,
        String lastError,
        boolean cleanupPending) {

    /** The {@code lastError} for an upload whose evidence was kept for reconciliation. */
    public static final String UPLOAD_RECOVERY_REQUIRED =
            "The upload could not be recorded. Its data was kept for recovery.";

    public DatasetStatus {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(uploadState, "uploadState");
        Objects.requireNonNull(disposition, "disposition");
        if ((jobId == null) != (jobState == null)) {
            throw new IllegalArgumentException("jobId and jobState must be both present or both absent");
        }
    }

    /** The fixed step text for a job state; honest names, never a percentage. */
    public static String stepFor(JobState state) {
        return switch (Objects.requireNonNull(state, "state")) {
            case PENDING -> "Waiting to start processing";
            case VALIDATING -> "Validating the CSV file";
            case CLASSIFYING -> "Choosing a storage tier";
            case STORING -> "Copying the file to its storage tier";
            case QUARANTINING -> "Copying the invalid file to quarantine";
            case COMPLETED -> "Processing completed";
            case FAILED -> "Processing failed";
        };
    }
}
