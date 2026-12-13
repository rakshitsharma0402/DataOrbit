package io.github.rakshitsharma0402.dataorbit.lineage.infrastructure;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageEdgeView;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageRelation;
import io.github.rakshitsharma0402.dataorbit.lineage.api.NewLineageEdge;
import io.github.rakshitsharma0402.dataorbit.lineage.application.LineageRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Lineage edges with JdbcClient (ADR-0001). Only {@code lineage_} tables. */
public final class JdbcLineageRepository implements LineageRepository {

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
        return jdbc.sql("""
                SELECT edge_id, source_version_id, source_label, target_version_id, job_id, relation, recorded_at
                FROM lineage_edges
                WHERE workspace_id = :workspace AND target_version_id = :target
                ORDER BY recorded_at, edge_id
                """)
                .param("workspace", workspaceId.value())
                .param("target", versionId.value())
                .query((rs, n) -> {
                    UUID source = rs.getObject("source_version_id", UUID.class);
                    return new LineageEdgeView(rs.getObject("edge_id", UUID.class),
                            source == null ? null : new AssetVersionId(source), rs.getString("source_label"),
                            new AssetVersionId(rs.getObject("target_version_id", UUID.class)),
                            new JobId(rs.getObject("job_id", UUID.class)),
                            LineageRelation.valueOf(rs.getString("relation")),
                            rs.getTimestamp("recorded_at").toInstant());
                })
                .list();
    }
}
