package io.github.rakshitsharma0402.dataorbit.ingestion;

import java.util.Objects;
import java.util.UUID;

/**
 * The upload did not complete, and storage inspection showed this attempt left nothing behind. The
 * claim was released, so a fresh attempt can start from byte zero (decision BE).
 */
public final class UploadIncompleteException extends RuntimeException {

    private final UUID datasetId;

    public UploadIncompleteException(UUID datasetId, Throwable cause) {
        super("the upload of dataset " + Objects.requireNonNull(datasetId, "datasetId")
                + " did not complete; nothing was stored", cause);
        this.datasetId = datasetId;
    }

    public UUID datasetId() {
        return datasetId;
    }
}
