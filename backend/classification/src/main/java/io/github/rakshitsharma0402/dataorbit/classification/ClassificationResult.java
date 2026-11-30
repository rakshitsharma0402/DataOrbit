package io.github.rakshitsharma0402.dataorbit.classification;

import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;
import java.util.Objects;
import java.util.UUID;

/**
 * The tier chosen for one dataset, with what it was decided from (handbook chapter 09).
 *
 * <p>It carries the size and the policy snapshot used, so that provenance records exactly what the
 * classifier saw and never pairs a tier with another policy. The constructor rejects a tier that
 * the policy would not choose for the size, so a contradictory result cannot exist.
 *
 * @param datasetId the dataset classified
 * @param sizeBytes the exact size classified, at least 0
 * @param tier the chosen tier; must equal {@code policy.tierFor(sizeBytes)}
 * @param policy the policy the tier was chosen with
 */
public record ClassificationResult(UUID datasetId, long sizeBytes, StorageTier tier, ClassificationPolicy policy) {

    public ClassificationResult {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(policy, "policy");
        StorageTier expected = policy.tierFor(sizeBytes);
        if (tier != expected) {
            throw new IllegalArgumentException("the policy places " + sizeBytes + " bytes in " + expected + ", not " + tier);
        }
    }
}
