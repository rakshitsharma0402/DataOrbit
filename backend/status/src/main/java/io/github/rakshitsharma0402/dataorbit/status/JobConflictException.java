package io.github.rakshitsharma0402.dataorbit.status;

import java.util.Objects;
import java.util.UUID;

/**
 * The dataset or job is not in the state, or not owned by the job and run, that the command
 * requires: the dataset is not ready, another job is active, the job has moved on, or this claim is
 * stale. The command changed nothing.
 */
public final class JobConflictException extends RuntimeException {

    private final UUID datasetId;

    public JobConflictException(UUID datasetId) {
        super("dataset " + Objects.requireNonNull(datasetId, "datasetId")
                + " is not in the processing state or ownership this command requires");
        this.datasetId = datasetId;
    }

    public UUID datasetId() {
        return datasetId;
    }
}
