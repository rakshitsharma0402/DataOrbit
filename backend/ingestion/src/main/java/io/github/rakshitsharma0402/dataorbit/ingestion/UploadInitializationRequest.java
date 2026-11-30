package io.github.rakshitsharma0402.dataorbit.ingestion;

import java.util.Objects;

/**
 * Asks to reserve a dataset identity for one upload (handbook chapters 07 and 15).
 *
 * <p>The filename is untrusted metadata: it may be empty, is at most 1,024 characters and may not
 * contain control characters (so it cannot forge log lines). It is never used as a path or key.
 *
 * @param originalFilename the filename the user chose
 * @param declaredSizeBytes the size the client declares, at least 0; an early screen only
 */
public record UploadInitializationRequest(String originalFilename, long declaredSizeBytes) {

    /** The longest accepted filename, in characters. */
    public static final int MAX_FILENAME_LENGTH = 1024;

    public UploadInitializationRequest {
        Objects.requireNonNull(originalFilename, "originalFilename");
        if (originalFilename.length() > MAX_FILENAME_LENGTH) {
            throw new IllegalArgumentException("originalFilename must be at most 1024 characters");
        }
        if (originalFilename.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("originalFilename must not contain control characters");
        }
        if (declaredSizeBytes < 0) {
            throw new IllegalArgumentException("declaredSizeBytes must not be negative");
        }
    }
}
