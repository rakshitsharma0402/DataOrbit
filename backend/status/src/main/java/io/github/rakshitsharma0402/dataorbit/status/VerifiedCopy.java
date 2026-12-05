package io.github.rakshitsharma0402.dataorbit.status;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A retained or quarantine copy that Storage has written and verified: its location, size and
 * SHA-256. The final outcome commands accept it only if size and SHA-256 equal the staged facts.
 *
 * @param location the verified copy
 * @param sizeBytes its size, at least 0
 * @param sha256 its lower-case hex SHA-256
 */
public record VerifiedCopy(ObjectLocation location, long sizeBytes, String sha256) {

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    public VerifiedCopy {
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(sha256, "sha256");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
        if (!SHA256.matcher(sha256).matches()) {
            throw new IllegalArgumentException("sha256 must be 64 lower-case hex characters");
        }
    }
}
