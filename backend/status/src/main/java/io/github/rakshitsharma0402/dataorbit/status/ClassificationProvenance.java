package io.github.rakshitsharma0402.dataorbit.status;

import java.util.Objects;
import java.util.UUID;

/**
 * Which policy revision classified a job's file, the size it classified and the tier it chose
 * (handbook chapter 09). Recorded on the job together, as the schema requires.
 *
 * @param policyId the recorded classification-policy revision that was in use
 * @param sizeBytes the classified size in bytes, at least 0
 * @param tier the chosen tier
 */
public record ClassificationProvenance(UUID policyId, long sizeBytes, RetentionTier tier) {

    public ClassificationProvenance {
        Objects.requireNonNull(policyId, "policyId");
        Objects.requireNonNull(tier, "tier");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
    }
}
