package io.github.rakshitsharma0402.dataorbit.status;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A dataset's committed upload facts, as read from PostgreSQL.
 *
 * @param datasetId the dataset
 * @param originalFilename the untrusted filename the user supplied
 * @param declaredSizeBytes the declared size
 * @param state the upload state
 * @param attemptId the current or last claimed attempt, or {@code null} in INITIALIZED
 * @param owner the run that owns the claim, or {@code null}
 * @param staged the staging facts, present once STAGED, otherwise {@code null}
 * @param createdAt when the dataset was initialized
 * @param updatedAt when the upload facts last changed
 */
public record DatasetUpload(
        UUID datasetId,
        String originalFilename,
        long declaredSizeBytes,
        UploadState state,
        UUID attemptId,
        ApplicationRunId owner,
        StagedUpload staged,
        Instant createdAt,
        Instant updatedAt) {

    public DatasetUpload {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(originalFilename, "originalFilename");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }
}
