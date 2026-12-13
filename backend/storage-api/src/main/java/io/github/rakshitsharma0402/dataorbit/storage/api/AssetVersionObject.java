package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;
import java.util.UUID;

/**
 * The content of one asset version (ADR-0018). Each version has its own object, so two versions can
 * never share bytes.
 *
 * @param workspaceId the workspace of the asset
 * @param assetId the asset
 * @param versionId the version, unique across all assets
 */
public record AssetVersionObject(UUID workspaceId, UUID assetId, UUID versionId) implements WorkspaceObject {

    public AssetVersionObject {
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(assetId, "assetId");
        Objects.requireNonNull(versionId, "versionId");
    }

    @Override
    public String objectKey() {
        return WORKSPACES + workspaceId + "/assets/" + assetId + "/versions/" + versionId + "/content";
    }
}
