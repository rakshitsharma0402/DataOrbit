package io.github.rakshitsharma0402.dataorbit.ingestion;

import java.util.Objects;
import java.util.UUID;

/**
 * The upload's outcome is uncertain: bytes of this attempt may exist but were not recorded as
 * STAGED. The dataset was marked RECOVERY_REQUIRED where the database allowed it, and every byte
 * was kept for reconciliation (decision BE, UPL-03). Never a success.
 */
public final class UploadRecoveryRequiredException extends RuntimeException {

    private final UUID datasetId;

    public UploadRecoveryRequiredException(UUID datasetId, Throwable cause) {
        super("the upload of dataset " + Objects.requireNonNull(datasetId, "datasetId")
                + " was not recorded; its evidence was kept for recovery", cause);
        this.datasetId = datasetId;
    }

    public UUID datasetId() {
        return datasetId;
    }
}
