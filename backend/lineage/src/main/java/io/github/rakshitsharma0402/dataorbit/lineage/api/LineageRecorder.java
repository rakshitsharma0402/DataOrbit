package io.github.rakshitsharma0402.dataorbit.lineage.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.util.List;

/** Records lineage edges (specification 02, section 2.10). */
public interface LineageRecorder {

    /**
     * Records edges inside the caller's finalize transaction, so a version and its lineage commit
     * together or not at all, and publishes {@code lineage.edges.recorded}. Edges are append-only.
     *
     * @throws IllegalStateException if no transaction is active
     */
    void record(WorkspaceContext context, List<NewLineageEdge> edges);
}
