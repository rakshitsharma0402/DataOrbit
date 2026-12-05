package io.github.rakshitsharma0402.dataorbit.status;

import java.util.Objects;
import java.util.UUID;

/** The dataset exists but holds no stored valid file: it is unprocessed, quarantined or expired. */
public final class DatasetNotDownloadableException extends RuntimeException {

    private final UUID datasetId;

    public DatasetNotDownloadableException(UUID datasetId) {
        super("dataset " + Objects.requireNonNull(datasetId, "datasetId") + " has no stored valid file");
        this.datasetId = datasetId;
    }

    public UUID datasetId() {
        return datasetId;
    }
}
