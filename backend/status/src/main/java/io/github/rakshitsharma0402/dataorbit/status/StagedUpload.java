package io.github.rakshitsharma0402.dataorbit.status;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The verified staging facts committed with STAGED (handbook chapter 07).
 *
 * @param location the finalized staged object
 * @param safeFilename the sanitized filename, kept as metadata only
 * @param sizeBytes the actual streamed size, at least 0
 * @param sha256 the lower-case hex SHA-256 of the staged bytes
 */
public record StagedUpload(ObjectLocation location, String safeFilename, long sizeBytes, String sha256) {

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    public StagedUpload {
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(safeFilename, "safeFilename");
        Objects.requireNonNull(sha256, "sha256");
        if (safeFilename.isBlank()) {
            throw new IllegalArgumentException("safeFilename must not be blank");
        }
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
        if (!SHA256.matcher(sha256).matches()) {
            throw new IllegalArgumentException("sha256 must be 64 lower-case hex characters");
        }
    }
}
