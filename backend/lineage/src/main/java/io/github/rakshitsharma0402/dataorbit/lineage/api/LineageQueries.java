package io.github.rakshitsharma0402.dataorbit.lineage.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.util.List;

/**
 * Reads recorded lineage (specification 02, section 2.10). Permission {@code lineage.read}. Every
 * query reads only the context's workspace, so lineage never crosses workspaces.
 */
public interface LineageQueries {

    /** The deepest graph a query may ask for. */
    int MAX_DEPTH = 10;

    /** The depth used when none is given; the lineage budget of specification 08 is measured at it. */
    int DEFAULT_DEPTH = 5;

    /** The most edges one graph returns; a larger graph is cut and marked truncated. */
    int MAX_EDGES = 2000;

    /** The edges whose target is the version, oldest first. */
    List<LineageEdgeView> sourcesOf(WorkspaceContext context, AssetVersionId versionId);

    /**
     * The lineage of a version up to {@code depth} edges away (1 to {@link #MAX_DEPTH}). A version
     * the workspace does not record lineage for gives an empty graph.
     */
    LineageGraph graph(WorkspaceContext context, AssetVersionId versionId, LineageDirection direction, int depth);

    /** Run provenance: the edges a job recorded, that is what it read and what it created, oldest first. */
    List<LineageEdgeView> recordedBy(WorkspaceContext context, JobId jobId);
}
