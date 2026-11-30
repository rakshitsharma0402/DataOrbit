package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;
import java.util.UUID;

/**
 * Read-only evidence about one object, used by reconciliation (handbook chapter 27).
 *
 * <p>Observed values are {@code null} when they could not be measured. A {@code FINALIZED} object
 * always has both; a {@code MISSING} object has neither.
 *
 * @param reference the object inspected
 * @param condition what inspection observed
 * @param observedSizeBytes the size measured, or {@code null}
 * @param observedSha256 the SHA-256 measured, or {@code null}
 * @param uploadAttemptId the upload attempt parsed from a staging object's name (ADR-0003), or {@code
 *     null} when the object is not a staging object or its name holds no attempt ID. An object without
 *     an attempt ID cannot be attributed to an upload and must be left untouched by reconciliation.
 */
public record ObjectEvidence(
        StorageReference reference,
        ObjectCondition condition,
        Long observedSizeBytes,
        String observedSha256,
        UUID uploadAttemptId) {

    public ObjectEvidence {
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(condition, "condition");
        if (observedSizeBytes != null) {
            Checks.requireNonNegative(observedSizeBytes, "observedSizeBytes");
        }
        if (observedSha256 != null) {
            Checks.requireSha256(observedSha256, "observedSha256");
        }
        boolean measured = observedSizeBytes != null || observedSha256 != null;
        boolean fullyMeasured = observedSizeBytes != null && observedSha256 != null;
        if (condition == ObjectCondition.FINALIZED && !fullyMeasured) {
            throw new IllegalArgumentException("FINALIZED evidence must include observed size and SHA-256");
        }
        if (condition == ObjectCondition.MISSING && measured) {
            throw new IllegalArgumentException("MISSING evidence must not include observed size or SHA-256");
        }
    }
}
