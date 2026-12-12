package io.github.rakshitsharma0402.dataorbit.catalog.api;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;

/**
 * An asset as the catalog shows it.
 *
 * @param assetId             the asset
 * @param workspaceId         its workspace
 * @param name                its name, unique among live assets of the workspace (case-insensitive)
 * @param type                what kind of data it holds
 * @param description         free text, or {@code null}
 * @param owner               the owning account, or {@code null}
 * @param tags                its tags, sorted
 * @param state               whether it is live
 * @param latestVersionNumber the highest available version number, or {@code null} without one
 * @param availableVersions   how many versions are available
 * @param createdAt           when it was registered
 * @param updatedAt           when its metadata or versions last changed; also its concurrency token
 * @param deletedAt           when its deletion was requested, or {@code null}
 */
public record AssetView(AssetId assetId, WorkspaceId workspaceId, String name, AssetType type, String description,
        AccountId owner, List<String> tags, AssetState state, Integer latestVersionNumber, int availableVersions,
        Instant createdAt, Instant updatedAt, Instant deletedAt) {

    public AssetView {
        Objects.requireNonNull(assetId, "assetId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        tags = List.copyOf(tags);
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }
}
