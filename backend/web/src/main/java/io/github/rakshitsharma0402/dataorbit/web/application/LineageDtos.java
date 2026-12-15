package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionState;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionSummary;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageDirection;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageEdgeView;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageRelation;
import java.time.Instant;
import java.util.List;

/** Request and response bodies of the lineage endpoints (#119). */
public final class LineageDtos {

    private LineageDtos() {
    }

    /**
     * A version on a lineage graph, in any state: deleted and purged versions stay on the graph and
     * say so.
     */
    public record LineageNode(String versionId, String assetId, String assetName, int versionNumber, String formatId,
            VersionState state, Instant createdAt) {
        static LineageNode of(VersionSummary summary) {
            return new LineageNode(summary.versionId().toString(), summary.assetId().toString(), summary.assetName(),
                    summary.versionNumber(), summary.formatId(), summary.state(), summary.createdAt());
        }
    }

    /**
     * A recorded edge. Exactly one of {@code sourceVersionId} and {@code sourceLabel} is set; the
     * label names an external source such as an uploaded file.
     */
    public record LineageEdge(String edgeId, String sourceVersionId, String sourceLabel, String targetVersionId,
            LineageRelation relation, String jobId, String pipelineVersionId, String nodeId, Instant recordedAt) {
        static LineageEdge of(LineageEdgeView edge) {
            return new LineageEdge(edge.edgeId().toString(),
                    edge.sourceVersion() == null ? null : edge.sourceVersion().toString(), edge.sourceLabel(),
                    edge.targetVersion().toString(), edge.relation(), edge.jobId().toString(),
                    edge.pipelineVersionId() == null ? null : edge.pipelineVersionId().toString(), edge.nodeId(),
                    edge.recordedAt());
        }
    }

    /** The lineage of one version: its versions and edges, and whether the graph was cut. */
    public record LineageGraphBody(String rootVersionId, LineageDirection direction, int depth, boolean truncated,
            List<LineageNode> nodes, List<LineageEdge> edges) {
    }

    /** Run provenance: what a job read and created. */
    public record JobLineageBody(String jobId, List<LineageNode> nodes, List<LineageEdge> edges) {
    }
}
