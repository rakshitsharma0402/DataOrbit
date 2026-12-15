package io.github.rakshitsharma0402.dataorbit.catalog.api;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;

/**
 * Read-only catalog queries (specification 02, section 2.2). Permission {@code asset.read}. Results
 * never include another workspace's assets.
 */
public interface CatalogQueries {

    /** An asset, live or deleted. */
    AssetView findAsset(WorkspaceContext context, AssetId assetId);

    /** The live asset with this name (compared case-insensitively, as names are unique), if any. */
    Optional<AssetView> findLiveAssetByName(WorkspaceContext context, String name);

    /** A version by number, in any state. */
    VersionView findVersion(WorkspaceContext context, AssetId assetId, int versionNumber);

    /** A version by ID, in any state, if it belongs to the context's workspace. */
    Optional<VersionView> findVersion(WorkspaceContext context, AssetVersionId versionId);

    /**
     * Short descriptions of the given versions of the context's workspace, in any state; IDs of
     * other workspaces and unknown IDs are left out. At most 5,000 IDs.
     */
    List<VersionSummary> summarize(WorkspaceContext context, Collection<AssetVersionId> versionIds);

    /** The newest available version, if the asset has one. */
    Optional<VersionView> latestVersion(WorkspaceContext context, AssetId assetId);

    /** An asset's versions in the given states, newest first. */
    Page<VersionView> versions(WorkspaceContext context, AssetId assetId, List<VersionState> states, PageRequest page);

    /** Metadata search. */
    Page<AssetView> search(WorkspaceContext context, AssetFilter filter, PageRequest page);

    /** The tag names in use in the workspace, sorted. */
    List<String> tags(WorkspaceContext context);

    /** Opens an available version's bytes for download. */
    VersionContent openContent(WorkspaceContext context, AssetId assetId, int versionNumber);
}
