package io.github.rakshitsharma0402.dataorbit.status;

import java.util.Objects;
import java.util.UUID;

/**
 * The dataset exists but is not in the state, or not owned by the attempt and run, that the command
 * requires: another request holds the claim, the upload has moved on, or this claim is stale. The
 * command changed nothing (decision BC).
 */
public final class UploadConflictException extends RuntimeException {

    private final UUID datasetId;

    public UploadConflictException(UUID datasetId) {
        super("dataset " + Objects.requireNonNull(datasetId, "datasetId")
                + " is not in the upload state or ownership this command requires");
        this.datasetId = datasetId;
    }

    public UUID datasetId() {
        return datasetId;
    }
}
