package io.github.rakshitsharma0402.dataorbit.lineage.infrastructure;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageEdgeView;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageRelation;
import io.github.rakshitsharma0402.dataorbit.lineage.api.NewLineageEdge;
import io.github.rakshitsharma0402.dataorbit.lineage.application.LineageRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Lineage edges with JdbcClient (ADR-0001). Only {@code lineage_} tables. */
public final class JdbcLineageRepository implements LineageRepository {

    private static final String EDGE_COLUMNS = """
            e.edge_id, e.source_version_id, e.source_label, e.target_version_id, e.job_id, e.relation,
            e.pipeline_version_id, e.node_id, e.recorded_at""";

    /*
     * Walks the edges breadth first with a recursive query. "near" is the version on the root's
     * side of an edge and "far" the version on the other side; every version keeps its smallest
     * distance, so a diamond is followed once per distance at most and the depth bounds the work.
     */
    private static final String WALK = """
            WITH RECURSIVE lineage_walk (version_id, distance) AS (
                SELECT CAST(:root AS uuid), 0
                UNION
                SELECT e.%2$s, w.distance + 1
                FROM lineage_walk w JOIN lineage_edges e ON e.%1$s = w.version_id
                WHERE e.workspace_id = :workspace AND e.%2$s IS NOT NULL AND w.distance + 1 < :depth
            ), lineage_reached AS (
                SELECT version_id, min(distance) AS distance FROM lineage_walk GROUP BY version_id
            )
            SELECT %3$s, r.distance
            FROM lineage_reached r JOIN lineage_edges e ON e.%1$s = r.version_id
            WHERE e.workspace_id = :workspace
            ORDER BY r.distance, e.recorded_at, e.edge_id
            LIMIT :limit
            """;

    private final JdbcClient jdbc;

    public JdbcLineageRepository(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public void insert(WorkspaceId workspaceId, UUID edgeId, NewLineageEdge edge, Instant recordedAt) {
        jdbc.sql("""
                INSERT INTO lineage_edges (edge_id, workspace_id, source_version_id, source_label, target_version_id,
                                           job_id, relation, pipeline_version_id, node_id, recorded_at)
                VALUES (:edge, :workspace, :source, :label, :target, :job, :relation, :pipeline, :node, :at)
                """)
                .param("edge", edgeId)
                .param("workspace", workspaceId.value())
                .param("source", edge.sourceVersion() == null ? null : edge.sourceVersion().value())
                .param("label", edge.sourceLabel())
                .param("target", edge.targetVersion().value())
                .param("job", edge.jobId().value())
                .param("relation", edge.relation().name())
                .param("pipeline", edge.pipelineVersionId())
                .param("node", edge.nodeId())
                .param("at", Timestamp.from(recordedAt))
                .update();
    }

    @Override
    public List<LineageEdgeView> sourcesOf(WorkspaceId workspaceId, AssetVersionId versionId) {
        return jdbc.sql("SELECT " + EDGE_COLUMNS + " FROM lineage_edges e"
                        + " WHERE e.workspace_id = :workspace AND e.target_version_id = :target"
                        + " ORDER BY e.recorded_at, e.edge_id")
                .param("workspace", workspaceId.value())
                .param("target", versionId.value())
                .query((rs, n) -> edge(rs))
                .list();
    }

    @Override
    public List<LineageEdgeView> walk(WorkspaceId workspaceId, AssetVersionId root, boolean upstream, int depth,
            int limit) {
        String near = upstream ? "target_version_id" : "source_version_id";
        String far = upstream ? "source_version_id" : "target_version_id";
        return jdbc.sql(WALK.formatted(near, far, EDGE_COLUMNS))
                .param("root", root.value())
                .param("workspace", workspaceId.value())
                .param("depth", depth)
                .param("limit", limit)
                .query((rs, n) -> edge(rs))
                .list();
    }

    @Override
    public List<LineageEdgeView> recordedBy(WorkspaceId workspaceId, JobId jobId) {
        return jdbc.sql("SELECT " + EDGE_COLUMNS + " FROM lineage_edges e"
                        + " WHERE e.workspace_id = :workspace AND e.job_id = :job ORDER BY e.recorded_at, e.edge_id")
                .param("workspace", workspaceId.value())
                .param("job", jobId.value())
                .query((rs, n) -> edge(rs))
                .list();
    }

    @Override
    public List<AssetVersionId> directTargets(WorkspaceId workspaceId, AssetVersionId versionId) {
        return jdbc.sql("SELECT DISTINCT target_version_id FROM lineage_edges"
                        + " WHERE workspace_id = :workspace AND source_version_id = :source")
                .param("workspace", workspaceId.value())
                .param("source", versionId.value())
                .query((rs, n) -> new AssetVersionId(rs.getObject(1, UUID.class)))
                .list();
    }

    private static LineageEdgeView edge(ResultSet rs) throws SQLException {
        UUID source = rs.getObject("source_version_id", UUID.class);
        return new LineageEdgeView(rs.getObject("edge_id", UUID.class),
                source == null ? null : new AssetVersionId(source), rs.getString("source_label"),
                new AssetVersionId(rs.getObject("target_version_id", UUID.class)),
                new JobId(rs.getObject("job_id", UUID.class)),
                LineageRelation.valueOf(rs.getString("relation")),
                rs.getObject("pipeline_version_id", UUID.class), rs.getString("node_id"),
                rs.getTimestamp("recorded_at").toInstant());
    }
}
