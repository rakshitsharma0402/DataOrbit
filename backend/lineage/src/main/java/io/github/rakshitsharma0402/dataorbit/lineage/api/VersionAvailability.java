package io.github.rakshitsharma0402.dataorbit.lineage.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.util.Collection;
import java.util.Set;

/**
 * Which versions are still available (not deleted or purged). Lineage depends only on
 * {@code kernel}, so the assembly supplies this from the catalog for the deletion guard.
 */
@FunctionalInterface
public interface VersionAvailability {

    /** The given versions of the context's workspace that are available. */
    Set<AssetVersionId> available(WorkspaceContext context, Collection<AssetVersionId> versions);
}
