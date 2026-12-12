package io.github.rakshitsharma0402.dataorbit.catalog.api;

import java.time.Instant;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;

/** Commands on assets (specification 02, section 2.2). Each runs in one short transaction with its event. */
public interface AssetCommands {

    /** Registers an asset. Permission {@code asset.write}. */
    AssetView register(WorkspaceContext context, NewAsset asset);

    /**
     * Changes an asset's metadata. Permission {@code asset.write}.
     *
     * @param expectedUpdatedAt the {@code updatedAt} the caller last saw; a different current value is
     *                          {@code STALE_RESOURCE}
     */
    AssetView update(WorkspaceContext context, AssetId assetId, Instant expectedUpdatedAt, AssetChange change);

    /**
     * Requests deletion of an asset and all its available versions, after every {@code DeletionGuard}
     * agreed for every version. Permission {@code asset.delete}. The asset's name is free afterwards.
     */
    DeletionResult requestDeletion(WorkspaceContext context, AssetId assetId);
}
