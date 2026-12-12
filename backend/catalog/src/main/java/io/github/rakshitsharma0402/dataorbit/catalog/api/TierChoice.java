package io.github.rakshitsharma0402.dataorbit.catalog.api;

import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;
import java.util.Objects;
import java.util.UUID;

/**
 * The storage tier a classification policy revision chose for a size.
 *
 * @param tier           the tier
 * @param policyId       the immutable policy revision that chose it
 * @param policyRevision that revision's number
 */
public record TierChoice(StorageTier tier, UUID policyId, int policyRevision) {

    public TierChoice {
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(policyId, "policyId");
        if (policyRevision < 1) {
            throw new IllegalArgumentException("policyRevision must be positive");
        }
    }
}
