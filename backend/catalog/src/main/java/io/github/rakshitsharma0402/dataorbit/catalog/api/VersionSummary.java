package io.github.rakshitsharma0402.dataorbit.catalog.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import java.time.Instant;
import java.util.Objects;

/**
 * A short description of a version with its asset's name, for pages that show many versions at once
 * (the lineage graph).
 *
 * @param versionId     the version
 * @param assetId       its asset
 * @param assetName     the asset's name
 * @param versionNumber its number within the asset
 * @param formatId      its format
 * @param state         its lifecycle state
 * @param sourceJobId   the operation that created it, or {@code null}
 * @param createdAt     when it was registered
 */
public record VersionSummary(AssetVersionId versionId, AssetId assetId, String assetName, int versionNumber,
        String formatId, VersionState state, JobId sourceJobId, Instant createdAt) {

    public VersionSummary {
        Objects.requireNonNull(versionId, "versionId");
        Objects.requireNonNull(assetId, "assetId");
        Objects.requireNonNull(assetName, "assetName");
        Objects.requireNonNull(formatId, "formatId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(createdAt, "createdAt");
    }
}
