package io.github.rakshitsharma0402.dataorbit.quality.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * An immutable revision of an asset's rules.
 *
 * @param ruleSetId the revision
 * @param assetId   the asset
 * @param revision  its number, from 1
 * @param rules     the rules in order
 * @param createdAt when it was defined
 */
public record RuleSetView(UUID ruleSetId, AssetId assetId, int revision, List<RuleView> rules, Instant createdAt) {

    public RuleSetView {
        Objects.requireNonNull(ruleSetId, "ruleSetId");
        Objects.requireNonNull(assetId, "assetId");
        rules = List.copyOf(rules);
        Objects.requireNonNull(createdAt, "createdAt");
    }
}
