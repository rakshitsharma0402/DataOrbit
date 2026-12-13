package io.github.rakshitsharma0402.dataorbit.lineage.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.util.List;

/**
 * Reads recorded lineage. M3 offers the direct sources of one version; graph traversal by depth
 * follows in M5 (specification 02, section 2.10). Permission {@code lineage.read}.
 */
public interface LineageQueries {

    /** The edges whose target is the version, oldest first. */
    List<LineageEdgeView> sourcesOf(WorkspaceContext context, AssetVersionId versionId);
}
