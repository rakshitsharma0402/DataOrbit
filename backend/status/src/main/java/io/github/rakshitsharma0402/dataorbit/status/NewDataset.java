package io.github.rakshitsharma0402.dataorbit.status;

import java.util.Objects;
import java.util.UUID;

/**
 * A dataset to create in INITIALIZED (handbook chapter 07).
 *
 * @param datasetId the new dataset's identity
 * @param originalFilename the filename the user supplied: untrusted metadata, possibly empty, at most
 *     1,024 characters; never used as a path or key
 * @param declaredSizeBytes the size the client declared, an early screen only; at least 0
 */
public record NewDataset(UUID datasetId, String originalFilename, long declaredSizeBytes) {

    /** The longest stored original filename, in characters (the schema's limit). */
    public static final int MAX_ORIGINAL_FILENAME_LENGTH = 1024;

    public NewDataset {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(originalFilename, "originalFilename");
        if (originalFilename.length() > MAX_ORIGINAL_FILENAME_LENGTH) {
            throw new IllegalArgumentException("originalFilename must be at most 1024 characters");
        }
        if (declaredSizeBytes < 0) {
            throw new IllegalArgumentException("declaredSizeBytes must not be negative");
        }
    }
}
