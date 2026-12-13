package io.github.rakshitsharma0402.dataorbit.lineage.application;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageEdgeView;
import io.github.rakshitsharma0402.dataorbit.lineage.api.NewLineageEdge;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Persistence of lineage edges, inside the caller's transaction. */
public interface LineageRepository {

    void insert(WorkspaceId workspaceId, UUID edgeId, NewLineageEdge edge, Instant recordedAt);

    List<LineageEdgeView> sourcesOf(WorkspaceId workspaceId, AssetVersionId versionId);
}
