package io.github.rakshitsharma0402.dataorbit.status;

import java.util.Objects;
import java.util.UUID;

/** No dataset has this ID. The command changed nothing (decision BC). */
public final class DatasetNotFoundException extends RuntimeException {

    private final UUID datasetId;

    public DatasetNotFoundException(UUID datasetId) {
        super("dataset " + Objects.requireNonNull(datasetId, "datasetId") + " does not exist");
        this.datasetId = datasetId;
    }

    public UUID datasetId() {
        return datasetId;
    }
}
