package io.github.rakshitsharma0402.dataorbit.catalog.application;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetFilter;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetView;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionRegistration;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionState;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionSummary;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionView;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;

/**
 * Persistence of the {@code catalog_} tables. Every query filters on the workspace; every state
 * change is conditional and reports whether exactly the expected rows changed.
 */
public interface CatalogRepository {

    /** Inserts an ACTIVE asset; false if a live asset of the workspace already has the name. */
    boolean insertAsset(AssetView asset, AccountId createdBy);

    Optional<AssetView> findAsset(WorkspaceId workspaceId, AssetId assetId);

    /** The ACTIVE asset whose name equals {@code name} ignoring case. */
    Optional<AssetView> findLiveAssetByName(WorkspaceId workspaceId, String name);

    /** Locks the asset row for the rest of the transaction (serializes version numbering and deletion). */
    Optional<AssetView> lockAsset(WorkspaceId workspaceId, AssetId assetId);

    /**
     * Updates name, description and owner when {@code updated_at} still equals {@code expected};
     * false otherwise. Throws {@code DuplicateKeyException} when the name is taken.
     */
    boolean updateAsset(WorkspaceId workspaceId, AssetId assetId, Instant expected, String name, String description,
            AccountId owner, Instant now);

    /** Sets the asset's tags, creating tag rows as needed. */
    void replaceTags(WorkspaceId workspaceId, AssetId assetId, List<String> tags, Instant now);

    /** Moves {@code updated_at} forward, for a change to the asset's versions. */
    void touchAsset(WorkspaceId workspaceId, AssetId assetId, Instant now);

    /** ACTIVE → DELETED; true if exactly one row changed. */
    boolean markAssetDeleted(WorkspaceId workspaceId, AssetId assetId, AccountId by, Instant now);

    /** The next version number of a locked asset. */
    int nextVersionNumber(AssetId assetId);

    /** Inserts an AVAILABLE version; throws {@code DuplicateKeyException} if the object is already used. */
    void insertVersion(WorkspaceId workspaceId, AssetId assetId, int versionNumber, VersionRegistration registration,
            AccountId createdBy, Instant now);

    Optional<VersionView> findVersion(WorkspaceId workspaceId, AssetId assetId, int versionNumber);

    Optional<VersionView> findVersion(WorkspaceId workspaceId, AssetVersionId versionId);

    /** A version by ID in any workspace, for system work (the purge task) only. */
    Optional<VersionView> findVersionForSystem(AssetVersionId versionId);

    List<VersionSummary> summarize(WorkspaceId workspaceId, Collection<AssetVersionId> versionIds);

    Optional<VersionView> latestAvailable(WorkspaceId workspaceId, AssetId assetId);

    List<VersionView> availableVersions(WorkspaceId workspaceId, AssetId assetId);

    Page<VersionView> versions(WorkspaceId workspaceId, AssetId assetId, List<VersionState> states, PageRequest page);

    /** AVAILABLE → DELETED with the window; true if exactly one row changed. */
    boolean markVersionDeleted(AssetVersionId versionId, AccountId by, Instant now, Instant purgeAfter);

    /** DELETED and past its window → PURGED; true if exactly one row changed. */
    boolean markVersionPurged(AssetVersionId versionId, Instant now);

    /**
     * Available versions of a workspace with no recorded schema, by version ID after {@code after}
     * ({@code null} for the first page). Only versions migrated from V1 have none.
     */
    List<VersionView> versionsWithoutSchema(WorkspaceId workspaceId, AssetVersionId after, int limit);

    /** Records the schema of a version that has none yet; false if it already has one or is gone. */
    boolean recordMissingSchema(AssetVersionId versionId, java.util.UUID schemaId);

    Page<AssetView> search(WorkspaceId workspaceId, AssetFilter filter, PageRequest page);

    List<String> tags(WorkspaceId workspaceId);
}
