package io.github.rakshitsharma0402.dataorbit.catalog.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;

/** Commands on asset versions (specification 02, section 2.2). */
public interface AssetVersionCommands {

    /**
     * Registers the next version of an asset. Joins the caller's transaction when there is one (the
     * finalize transaction of ingestion or a pipeline), so the version exists only if the caller's
     * other facts commit too. Permission {@code asset.write}.
     */
    VersionView register(WorkspaceContext context, AssetId assetId, VersionRegistration registration);

    /**
     * Marks a version deleted after every {@code DeletionGuard} agreed, and schedules its purge after
     * the retention window. Permission {@code asset.delete}.
     */
    DeletionResult requestDeletion(WorkspaceContext context, AssetId assetId, int versionNumber);
}
