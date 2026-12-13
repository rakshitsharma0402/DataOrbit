package io.github.rakshitsharma0402.dataorbit.pipelines.infrastructure;

import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.QualityRuleOutcome;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.RunStepView;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.StepState;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.RunStepRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Run steps with JdbcClient (ADR-0001). Only {@code pipelines_} tables. */
public final class JdbcRunStepRepository implements RunStepRepository {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcClient jdbc;

    public JdbcRunStepRepository(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public void prepare(WorkspaceId workspaceId, JobId jobId, UUID pipelineVersionId, int jobAttempt,
            List<PlannedStep> steps) {
        for (PlannedStep step : steps) {
            jdbc.sql("""
                    INSERT INTO pipelines_run_steps
                        (job_id, node_id, workspace_id, pipeline_version_id, position, node_type, job_attempt, state)
                    VALUES (:job, :node, :workspace, :version, :position, :type, :attempt, 'PENDING')
                    ON CONFLICT (job_id, node_id) DO UPDATE SET
                        job_attempt = EXCLUDED.job_attempt, state = 'PENDING', attempts = 0, started_at = NULL,
                        finished_at = NULL, row_count = NULL, output_alias = NULL, output_asset_id = NULL,
                        output_version_id = NULL, output_size_bytes = NULL, output_sha256 = NULL,
                        quality_outcome = NULL, quality_results = NULL, failure_code = NULL, safe_diagnostic = NULL
                    """)
                    .param("job", jobId.value())
                    .param("node", step.nodeId())
                    .param("workspace", workspaceId.value())
                    .param("version", pipelineVersionId)
                    .param("position", step.position())
                    .param("type", step.nodeType())
                    .param("attempt", jobAttempt)
                    .update();
        }
    }

    @Override
    public void started(JobId jobId, String nodeId, int attempt, Instant now) {
        jdbc.sql("""
                UPDATE pipelines_run_steps SET state = 'RUNNING', attempts = :attempt,
                    started_at = COALESCE(started_at, :now), failure_code = NULL, safe_diagnostic = NULL
                WHERE job_id = :job AND node_id = :node
                """)
                .param("attempt", attempt)
                .param("now", Timestamp.from(now))
                .param("job", jobId.value())
                .param("node", nodeId)
                .update();
    }

    @Override
    public void succeeded(JobId jobId, String nodeId, Long rowCount, Instant now) {
        jdbc.sql("""
                UPDATE pipelines_run_steps SET state = 'SUCCEEDED', row_count = :rows, finished_at = :now
                WHERE job_id = :job AND node_id = :node
                """)
                .param("rows", rowCount)
                .param("now", Timestamp.from(now))
                .param("job", jobId.value())
                .param("node", nodeId)
                .update();
    }

    @Override
    public void quality(JobId jobId, String nodeId, String outcome, String resultsJson) {
        jdbc.sql("""
                UPDATE pipelines_run_steps SET quality_outcome = :outcome, quality_results = CAST(:results AS jsonb)
                WHERE job_id = :job AND node_id = :node
                """)
                .param("outcome", outcome)
                .param("results", resultsJson)
                .param("job", jobId.value())
                .param("node", nodeId)
                .update();
    }

    @Override
    public void written(JobId jobId, String nodeId, WrittenOutput output) {
        jdbc.sql("""
                UPDATE pipelines_run_steps SET output_alias = :alias, output_asset_id = :asset,
                    output_version_id = :version, output_size_bytes = :size, output_sha256 = :sha
                WHERE job_id = :job AND node_id = :node
                """)
                .param("alias", output.alias())
                .param("asset", output.assetId())
                .param("version", output.versionId())
                .param("size", output.sizeBytes())
                .param("sha", output.sha256())
                .param("job", jobId.value())
                .param("node", nodeId)
                .update();
    }

    @Override
    public void failed(JobId jobId, String nodeId, String failureCode, String safeDiagnostic, Instant now) {
        jdbc.sql("""
                UPDATE pipelines_run_steps SET state = 'FAILED', failure_code = :code, safe_diagnostic = :diagnostic,
                    finished_at = :now
                WHERE job_id = :job AND node_id = :node
                """)
                .param("code", failureCode)
                .param("diagnostic", safeDiagnostic)
                .param("now", Timestamp.from(now))
                .param("job", jobId.value())
                .param("node", nodeId)
                .update();
    }

    @Override
    public void finishOpen(JobId jobId, List<StepState> from, StepState to, Instant now) {
        jdbc.sql("""
                UPDATE pipelines_run_steps SET state = :to,
                    finished_at = CASE WHEN started_at IS NULL THEN NULL ELSE CAST(:now AS TIMESTAMPTZ) END
                WHERE job_id = :job AND state IN (:from)
                """)
                .param("to", to.name())
                .param("now", Timestamp.from(now))
                .param("job", jobId.value())
                .param("from", from.stream().map(Enum::name).toList())
                .update();
    }

    @Override
    public List<RunStepView> steps(WorkspaceId workspaceId, JobId jobId) {
        return jdbc.sql("""
                SELECT node_id, node_type, position, state, attempts, started_at, finished_at, row_count, output_alias,
                    output_asset_id, output_version_id, quality_outcome, quality_results::text AS quality_results,
                    failure_code, safe_diagnostic
                FROM pipelines_run_steps WHERE job_id = :job AND workspace_id = :workspace ORDER BY position
                """)
                .param("job", jobId.value())
                .param("workspace", workspaceId.value())
                .query(JdbcRunStepRepository::step)
                .list();
    }

    @Override
    public Optional<WrittenOutput> written(JobId jobId, String nodeId, int jobAttempt) {
        return jdbc.sql("""
                SELECT output_alias, output_asset_id, output_version_id, output_size_bytes, output_sha256
                FROM pipelines_run_steps
                WHERE job_id = :job AND node_id = :node AND job_attempt = :attempt AND output_version_id IS NOT NULL
                """)
                .param("job", jobId.value())
                .param("node", nodeId)
                .param("attempt", jobAttempt)
                .query((rs, n) -> new WrittenOutput(rs.getString("output_alias"), rs.getObject("output_asset_id", UUID.class),
                        rs.getObject("output_version_id", UUID.class), rs.getLong("output_size_bytes"),
                        rs.getString("output_sha256")))
                .optional();
    }

    private static RunStepView step(ResultSet rs, int row) throws SQLException {
        long rows = rs.getLong("row_count");
        Long rowCount = rs.wasNull() ? null : rows;
        return new RunStepView(rs.getString("node_id"), rs.getString("node_type"), rs.getInt("position"),
                StepState.valueOf(rs.getString("state")), rs.getInt("attempts"), instant(rs, "started_at"),
                instant(rs, "finished_at"), rowCount, rs.getString("output_alias"),
                rs.getObject("output_asset_id", UUID.class), rs.getObject("output_version_id", UUID.class),
                rs.getString("quality_outcome"), rules(rs.getString("quality_results")), rs.getString("failure_code"),
                rs.getString("safe_diagnostic"));
    }

    private static List<QualityRuleOutcome> rules(String json) {
        List<QualityRuleOutcome> rules = new ArrayList<>();
        if (json == null) {
            return rules;
        }
        for (JsonNode r : JSON.readTree(json)) {
            List<Long> lines = new ArrayList<>();
            for (JsonNode line : r.path("failingLines")) {
                lines.add(line.asLong());
            }
            rules.add(new QualityRuleOutcome(r.get("rule").asString(),
                    r.path("column").isString() ? r.get("column").asString() : null, r.get("status").asString(),
                    r.path("failingCount").asLong(), lines));
        }
        return rules;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
