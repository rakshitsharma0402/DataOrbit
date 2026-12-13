package io.github.rakshitsharma0402.dataorbit.quality.infrastructure;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.quality.api.ColumnProfile;
import io.github.rakshitsharma0402.dataorbit.quality.api.ProfileView;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityEvaluation;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityOutcome;
import io.github.rakshitsharma0402.dataorbit.quality.api.ReportView;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleDefinition;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleResult;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleSetView;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleSeverity;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleType;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleView;
import io.github.rakshitsharma0402.dataorbit.quality.application.QualityRepository;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Rule sets, reports and profiles with JdbcClient (ADR-0001). Only {@code quality_} tables. */
public final class JdbcQualityRepository implements QualityRepository {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() { };
    private static final TypeReference<List<Long>> LINES = new TypeReference<>() { };
    private static final TypeReference<List<ColumnProfile>> COLUMNS = new TypeReference<>() { };
    /** Advisory lock class of rule set revisions (two-key form, apart from the one-key ownership lock). */
    private static final int RULE_SET_LOCK_CLASS = 0x51A1;

    private final JdbcClient jdbc;

    public JdbcQualityRepository(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public int lockNextRevision(WorkspaceId workspaceId, AssetId assetId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(:class, hashtext(:asset))")
                .param("class", RULE_SET_LOCK_CLASS)
                .param("asset", assetId.value().toString())
                .query((rs, n) -> 1)
                .single();
        return jdbc.sql("""
                SELECT COALESCE(MAX(revision), 0) + 1 FROM quality_rule_sets
                WHERE workspace_id = :workspace AND asset_id = :asset
                """)
                .param("workspace", workspaceId.value())
                .param("asset", assetId.value())
                .query(Integer.class)
                .single();
    }

    @Override
    public void insertRuleSet(WorkspaceId workspaceId, RuleSetView ruleSet, AccountId createdBy) {
        jdbc.sql("""
                INSERT INTO quality_rule_sets (rule_set_id, workspace_id, asset_id, revision, created_by, created_at)
                VALUES (:id, :workspace, :asset, :revision, :by, :at)
                """)
                .param("id", ruleSet.ruleSetId())
                .param("workspace", workspaceId.value())
                .param("asset", ruleSet.assetId().value())
                .param("revision", ruleSet.revision())
                .param("by", createdBy == null ? null : createdBy.value())
                .param("at", Timestamp.from(ruleSet.createdAt()))
                .update();
        for (RuleView rule : ruleSet.rules()) {
            RuleDefinition definition = rule.definition();
            jdbc.sql("""
                    INSERT INTO quality_rules (rule_id, rule_set_id, position, rule_type, column_name, parameters, severity)
                    VALUES (:id, :set, :position, :type, :column, CAST(:parameters AS jsonb), :severity)
                    """)
                    .param("id", rule.ruleId())
                    .param("set", ruleSet.ruleSetId())
                    .param("position", rule.position())
                    .param("type", definition.type().name())
                    .param("column", definition.column())
                    .param("parameters", JSON.writeValueAsString(parameters(definition)))
                    .param("severity", definition.severity().name())
                    .update();
        }
    }

    private static Map<String, Object> parameters(RuleDefinition definition) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        if (definition.min() != null) {
            parameters.put("min", definition.min().toString());
        }
        if (definition.max() != null) {
            parameters.put("max", definition.max().toString());
        }
        if (definition.pattern() != null) {
            parameters.put("pattern", definition.pattern());
        }
        if (definition.values() != null) {
            parameters.put("values", definition.values());
        }
        return parameters;
    }

    @Override
    public Optional<RuleSetView> currentRuleSet(WorkspaceId workspaceId, AssetId assetId) {
        return jdbc.sql("""
                SELECT rule_set_id, revision, created_at FROM quality_rule_sets
                WHERE workspace_id = :workspace AND asset_id = :asset
                ORDER BY revision DESC LIMIT 1
                """)
                .param("workspace", workspaceId.value())
                .param("asset", assetId.value())
                .query((rs, n) -> new Object[] {rs.getObject("rule_set_id", UUID.class), rs.getInt("revision"),
                        rs.getTimestamp("created_at").toInstant()})
                .optional()
                .map(row -> new RuleSetView((UUID) row[0], assetId, (Integer) row[1], rules((UUID) row[0]),
                        (Instant) row[2]));
    }

    private List<RuleView> rules(UUID ruleSetId) {
        return jdbc.sql("""
                SELECT rule_id, position, rule_type, column_name, parameters::text AS parameters, severity
                FROM quality_rules WHERE rule_set_id = :set ORDER BY position
                """)
                .param("set", ruleSetId)
                .query((rs, n) -> new RuleView(rs.getObject("rule_id", UUID.class), rs.getInt("position"),
                        definition(rs.getString("rule_type"), rs.getString("column_name"),
                                rs.getString("parameters"), rs.getString("severity"))))
                .list();
    }

    @SuppressWarnings("unchecked")
    private static RuleDefinition definition(String type, String column, String json, String severity) {
        Map<String, Object> parameters = JSON.readValue(json, MAP);
        Object min = parameters.get("min");
        Object max = parameters.get("max");
        return new RuleDefinition(RuleType.valueOf(type), column,
                min == null ? null : new BigDecimal(min.toString()), max == null ? null : new BigDecimal(max.toString()),
                (String) parameters.get("pattern"), (List<String>) parameters.get("values"),
                RuleSeverity.valueOf(severity));
    }

    @Override
    public void insertReport(WorkspaceId workspaceId, UUID reportId, AssetVersionId versionId, JobId jobId,
            QualityEvaluation evaluation, Instant evaluatedAt) {
        RuleSetView ruleSet = evaluation.ruleSet();
        long failed = evaluation.results().stream().filter(r -> r.status() == QualityOutcome.FAILED).count();
        jdbc.sql("""
                INSERT INTO quality_reports (report_id, workspace_id, version_id, rule_set_id, job_id, outcome,
                                             rule_count, failed_count, evaluated_at)
                VALUES (:id, :workspace, :version, :set, :job, :outcome, :rules, :failed, :at)
                """)
                .param("id", reportId)
                .param("workspace", workspaceId.value())
                .param("version", versionId.value())
                .param("set", ruleSet == null ? null : ruleSet.ruleSetId())
                .param("job", jobId == null ? null : jobId.value())
                .param("outcome", evaluation.outcome().name())
                .param("rules", evaluation.results().size())
                .param("failed", (int) failed)
                .param("at", Timestamp.from(evaluatedAt))
                .update();
        for (RuleResult result : evaluation.results()) {
            jdbc.sql("""
                    INSERT INTO quality_rule_results (report_id, rule_id, status, failing_count, metrics, sample)
                    VALUES (:report, :rule, :status, :failing, CAST(:metrics AS jsonb), CAST(:sample AS jsonb))
                    """)
                    .param("report", reportId)
                    .param("rule", result.ruleId())
                    .param("status", result.status().name())
                    .param("failing", result.failingCount())
                    .param("metrics", JSON.writeValueAsString(result.metrics()))
                    .param("sample", JSON.writeValueAsString(result.failingLines()))
                    .update();
        }
    }

    @Override
    public boolean insertProfile(WorkspaceId workspaceId, AssetVersionId versionId, QualityEvaluation evaluation,
            Instant profiledAt) {
        return jdbc.sql("""
                INSERT INTO quality_profiles (version_id, workspace_id, row_count, columns, profiled_at)
                VALUES (:version, :workspace, :rows, CAST(:columns AS jsonb), :at)
                ON CONFLICT (version_id) DO NOTHING
                """)
                .param("version", versionId.value())
                .param("workspace", workspaceId.value())
                .param("rows", evaluation.rowCount())
                .param("columns", JSON.writeValueAsString(evaluation.columns()))
                .param("at", Timestamp.from(profiledAt))
                .update() == 1;
    }

    @Override
    public List<ReportView> reportsForVersion(WorkspaceId workspaceId, AssetVersionId versionId) {
        record Row(UUID reportId, UUID ruleSetId, Integer revision, UUID jobId, String outcome, Instant at) {
        }
        List<Row> rows = jdbc.sql("""
                SELECT r.report_id, r.rule_set_id, s.revision, r.job_id, r.outcome, r.evaluated_at
                FROM quality_reports r LEFT JOIN quality_rule_sets s ON s.rule_set_id = r.rule_set_id
                WHERE r.workspace_id = :workspace AND r.version_id = :version
                ORDER BY r.evaluated_at DESC, r.report_id
                """)
                .param("workspace", workspaceId.value())
                .param("version", versionId.value())
                .query((rs, n) -> new Row(rs.getObject("report_id", UUID.class),
                        rs.getObject("rule_set_id", UUID.class), (Integer) rs.getObject("revision"),
                        rs.getObject("job_id", UUID.class), rs.getString("outcome"),
                        rs.getTimestamp("evaluated_at").toInstant()))
                .list();
        List<ReportView> reports = new ArrayList<>(rows.size());
        for (Row row : rows) {
            List<ReportView.Entry> entries = jdbc.sql("""
                    SELECT q.rule_id, q.position, q.rule_type, q.column_name, q.parameters::text AS parameters,
                           q.severity, x.status, x.failing_count, x.metrics::text AS metrics, x.sample::text AS sample
                    FROM quality_rule_results x JOIN quality_rules q ON q.rule_id = x.rule_id
                    WHERE x.report_id = :report ORDER BY q.position
                    """)
                    .param("report", row.reportId())
                    .query((rs, n) -> {
                        UUID ruleId = rs.getObject("rule_id", UUID.class);
                        RuleView rule = new RuleView(ruleId, rs.getInt("position"),
                                definition(rs.getString("rule_type"), rs.getString("column_name"),
                                        rs.getString("parameters"), rs.getString("severity")));
                        RuleResult result = new RuleResult(ruleId, QualityOutcome.valueOf(rs.getString("status")),
                                rs.getLong("failing_count"), JSON.readValue(rs.getString("metrics"), MAP),
                                JSON.readValue(rs.getString("sample"), LINES));
                        return new ReportView.Entry(rule, result);
                    })
                    .list();
            reports.add(new ReportView(row.reportId(), versionId, row.ruleSetId(), row.revision(),
                    row.jobId() == null ? null : new JobId(row.jobId()), QualityOutcome.valueOf(row.outcome()),
                    entries, row.at()));
        }
        return reports;
    }

    @Override
    public Optional<ProfileView> profile(WorkspaceId workspaceId, AssetVersionId versionId) {
        return jdbc.sql("""
                SELECT row_count, columns::text AS columns, profiled_at FROM quality_profiles
                WHERE workspace_id = :workspace AND version_id = :version
                """)
                .param("workspace", workspaceId.value())
                .param("version", versionId.value())
                .query((rs, n) -> new ProfileView(versionId, rs.getLong("row_count"),
                        JSON.readValue(rs.getString("columns"), COLUMNS), rs.getTimestamp("profiled_at").toInstant()))
                .optional();
    }
}
