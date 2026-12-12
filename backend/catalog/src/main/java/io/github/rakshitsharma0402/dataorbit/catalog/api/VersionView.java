package io.github.rakshitsharma0402.dataorbit.catalog.api;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;

/**
 * One version of an asset. {@code reference} is for other domains that read or remove its bytes
 * through {@code storage-api}; it is never shown to users.
 *
 * @param versionId      the version, unique across all assets
 * @param assetId        its asset
 * @param workspaceId    its workspace
 * @param versionNumber  1, 2, 3 ... per asset
 * @param formatId       {@code csv}, {@code json}, {@code jsonl} or {@code parquet}
 * @param formatOptions  the format's recorded options (the CSV dialect), possibly empty
 * @param schemaId       the registered schema, or {@code null} while none is recorded
 * @param reference      where its bytes are
 * @param sizeBytes      its size in bytes
 * @param sha256         the SHA-256 of its bytes
 * @param tier           the storage tier chosen by the classification policy
 * @param policyId       the immutable classification policy revision that chose the tier
 * @param policyRevision that revision's number
 * @param sourceJobId    the operation that created it, or {@code null}
 * @param state          its lifecycle state
 * @param createdAt      when it was registered
 * @param createdBy      who registered it, or {@code null} for system and migrated versions
 * @param deletedAt      when its deletion was requested, or {@code null}
 * @param deletedBy      who requested it, or {@code null}
 * @param purgeAfter     when its bytes may be removed, or {@code null}
 * @param purgedAt       when its bytes were removed, or {@code null}
 */
public record VersionView(AssetVersionId versionId, AssetId assetId, WorkspaceId workspaceId, int versionNumber,
        String formatId, Map<String, String> formatOptions, UUID schemaId, StorageReference reference, long sizeBytes,
        String sha256, StorageTier tier, UUID policyId, int policyRevision, JobId sourceJobId, VersionState state,
        Instant createdAt, AccountId createdBy, Instant deletedAt, AccountId deletedBy, Instant purgeAfter,
        Instant purgedAt) {

    public VersionView {
        Objects.requireNonNull(versionId, "versionId");
        Objects.requireNonNull(assetId, "assetId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(formatId, "formatId");
        formatOptions = Map.copyOf(formatOptions);
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(sha256, "sha256");
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(policyId, "policyId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(createdAt, "createdAt");
    }
}
