package io.github.rakshitsharma0402.dataorbit.pipelines.infrastructure;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PipelineId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineView;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.SourceFormat;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.ValidationState;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.PipelineRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Pipelines and versions with JdbcClient (ADR-0001). Only {@code pipelines_} tables. */
public final class JdbcPipelineRepository implements PipelineRepository {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String PIPELINE_COLUMNS = """
            p.pipeline_id, p.workspace_id, p.name, p.description, p.active_version_id, p.created_at, p.updated_at,
            (SELECT v.version_number FROM pipelines_definition_versions v
              WHERE v.pipeline_version_id = p.active_version_id) AS active_number,
            (SELECT MAX(v.version_number) FROM pipelines_definition_versions v
              WHERE v.pipeline_id = p.pipeline_id) AS latest_number
            """;

    private static final String VERSION_COLUMNS = """
            pipeline_version_id, pipeline_id, version_number, source_format, source_text, canonical::text AS canonical,
            schema_version, sha256, validation_state, validation_errors::text AS validation_errors, created_by, created_at
            """;

    private final JdbcClient jdbc;

    public JdbcPipelineRepository(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public void insertPipeline(WorkspaceId workspaceId, PipelineId pipelineId, String name, String description,
            AccountId createdBy, Instant now) {
        jdbc.sql("""
                INSERT INTO pipelines_definitions
                    (pipeline_id, workspace_id, name, description, state, created_by, created_at, updated_at)
                VALUES (:id, :workspace, :name, :description, 'ACTIVE', :by, :at, :at)
                """)
                .param("id", pipelineId.value())
                .param("workspace", workspaceId.value())
                .param("name", name)
                .param("description", description)
                .param("by", createdBy == null ? null : createdBy.value())
                .param("at", Timestamp.from(now))
                .update();
    }

    @Override
    public Optional<PipelineView> lockPipeline(WorkspaceId workspaceId, PipelineId pipelineId) {
        jdbc.sql("SELECT pipeline_id FROM pipelines_definitions WHERE pipeline_id = :id AND workspace_id = :workspace FOR UPDATE")
                .param("id", pipelineId.value())
                .param("workspace", workspaceId.value())
                .query(UUID.class)
                .optional();
        return find(workspaceId, pipelineId);
    }

    @Override
    public int nextVersionNumber(PipelineId pipelineId) {
        return jdbc.sql("SELECT COALESCE(MAX(version_number), 0) + 1 FROM pipelines_definition_versions WHERE pipeline_id = :id")
                .param("id", pipelineId.value())
                .query(Integer.class)
                .single();
    }

    @Override
    public void insertVersion(WorkspaceId workspaceId, StoredVersion version) {
        List<Map<String, String>> errors = new ArrayList<>();
        for (FieldError error : version.validationErrors()) {
            Map<String, String> item = new LinkedHashMap<>();
            item.put("field", error.field());
            item.put("code", error.code());
            item.put("message", error.message());
            errors.add(item);
        }
        jdbc.sql("""
                INSERT INTO pipelines_definition_versions
                    (pipeline_version_id, pipeline_id, workspace_id, version_number, source_format, source_text,
                     canonical, schema_version, sha256, validation_state, validation_errors, created_by, created_at)
                VALUES (:id, :pipeline, :workspace, :number, :format, :text, CAST(:canonical AS jsonb), :schema,
                        :sha256, :state, CAST(:errors AS jsonb), :by, :at)
                """)
                .param("id", version.versionId())
                .param("pipeline", version.pipelineId().value())
                .param("workspace", workspaceId.value())
                .param("number", version.versionNumber())
                .param("format", version.sourceFormat().name())
                .param("text", version.sourceText())
                .param("canonical", version.canonical())
                .param("schema", version.schemaVersion())
                .param("sha256", version.sha256())
                .param("state", version.validationState().name())
                .param("errors", JSON.writeValueAsString(errors))
                .param("by", version.createdBy() == null ? null : version.createdBy().value())
                .param("at", Timestamp.from(version.createdAt()))
                .update();
    }

    @Override
    public boolean activate(WorkspaceId workspaceId, PipelineId pipelineId, UUID versionId, String description,
            Instant now) {
        return jdbc.sql("""
                UPDATE pipelines_definitions SET active_version_id = :version, description = :description, updated_at = :at
                WHERE pipeline_id = :id AND workspace_id = :workspace
                """)
                .param("version", versionId)
                .param("description", description)
                .param("at", Timestamp.from(now))
                .param("id", pipelineId.value())
                .param("workspace", workspaceId.value())
                .update() == 1;
    }

    @Override
    public Optional<PipelineView> find(WorkspaceId workspaceId, PipelineId pipelineId) {
        return jdbc.sql("SELECT " + PIPELINE_COLUMNS
                        + " FROM pipelines_definitions p WHERE p.pipeline_id = :id AND p.workspace_id = :workspace")
                .param("id", pipelineId.value())
                .param("workspace", workspaceId.value())
                .query(JdbcPipelineRepository::pipeline)
                .optional();
    }

    @Override
    public Optional<PipelineView> findByName(WorkspaceId workspaceId, String name) {
        return jdbc.sql("SELECT " + PIPELINE_COLUMNS + """
                 FROM pipelines_definitions p WHERE p.workspace_id = :workspace AND p.name = :name AND p.state = 'ACTIVE'
                """)
                .param("workspace", workspaceId.value())
                .param("name", name)
                .query(JdbcPipelineRepository::pipeline)
                .optional();
    }

    @Override
    public List<PipelineView> list(WorkspaceId workspaceId, PageRequest page) {
        return jdbc.sql("SELECT " + PIPELINE_COLUMNS + """
                 FROM pipelines_definitions p WHERE p.workspace_id = :workspace AND p.state = 'ACTIVE'
                ORDER BY p.name LIMIT :limit OFFSET :offset
                """)
                .param("workspace", workspaceId.value())
                .param("limit", page.size())
                .param("offset", (long) page.number() * page.size())
                .query(JdbcPipelineRepository::pipeline)
                .list();
    }

    @Override
    public long count(WorkspaceId workspaceId) {
        return jdbc.sql("SELECT count(*) FROM pipelines_definitions WHERE workspace_id = :workspace AND state = 'ACTIVE'")
                .param("workspace", workspaceId.value())
                .query(Long.class)
                .single();
    }

    @Override
    public Optional<StoredVersion> version(WorkspaceId workspaceId, PipelineId pipelineId, int versionNumber) {
        return jdbc.sql("SELECT " + VERSION_COLUMNS + """
                 FROM pipelines_definition_versions
                WHERE workspace_id = :workspace AND pipeline_id = :pipeline AND version_number = :number
                """)
                .param("workspace", workspaceId.value())
                .param("pipeline", pipelineId.value())
                .param("number", versionNumber)
                .query(JdbcPipelineRepository::version)
                .optional();
    }

    @Override
    public Optional<StoredVersion> version(WorkspaceId workspaceId, UUID versionId) {
        return jdbc.sql("SELECT " + VERSION_COLUMNS
                        + " FROM pipelines_definition_versions WHERE workspace_id = :workspace AND pipeline_version_id = :id")
                .param("workspace", workspaceId.value())
                .param("id", versionId)
                .query(JdbcPipelineRepository::version)
                .optional();
    }

    @Override
    public List<StoredVersion> versions(WorkspaceId workspaceId, PipelineId pipelineId, PageRequest page) {
        return jdbc.sql("SELECT " + VERSION_COLUMNS + """
                 FROM pipelines_definition_versions WHERE workspace_id = :workspace AND pipeline_id = :pipeline
                ORDER BY version_number DESC LIMIT :limit OFFSET :offset
                """)
                .param("workspace", workspaceId.value())
                .param("pipeline", pipelineId.value())
                .param("limit", page.size())
                .param("offset", (long) page.number() * page.size())
                .query(JdbcPipelineRepository::version)
                .list();
    }

    @Override
    public long countVersions(WorkspaceId workspaceId, PipelineId pipelineId) {
        return jdbc.sql("SELECT count(*) FROM pipelines_definition_versions WHERE workspace_id = :workspace AND pipeline_id = :pipeline")
                .param("workspace", workspaceId.value())
                .param("pipeline", pipelineId.value())
                .query(Long.class)
                .single();
    }

    private static PipelineView pipeline(ResultSet rs, int row) throws SQLException {
        int active = rs.getInt("active_number");
        boolean hasActive = !rs.wasNull();
        return new PipelineView(new PipelineId(rs.getObject("pipeline_id", UUID.class)),
                new WorkspaceId(rs.getObject("workspace_id", UUID.class)), rs.getString("name"),
                rs.getString("description"), rs.getObject("active_version_id", UUID.class),
                hasActive ? active : null, rs.getInt("latest_number"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
    }

    private static StoredVersion version(ResultSet rs, int row) throws SQLException {
        List<FieldError> errors = new ArrayList<>();
        for (JsonNode item : JSON.readTree(rs.getString("validation_errors"))) {
            errors.add(new FieldError(item.path("field").asString(""), item.path("code").asString(""),
                    item.path("message").asString("")));
        }
        UUID createdBy = rs.getObject("created_by", UUID.class);
        return new StoredVersion(rs.getObject("pipeline_version_id", UUID.class),
                new PipelineId(rs.getObject("pipeline_id", UUID.class)), rs.getInt("version_number"),
                SourceFormat.valueOf(rs.getString("source_format")), rs.getString("source_text"),
                rs.getString("canonical"), rs.getInt("schema_version"), rs.getString("sha256"),
                ValidationState.valueOf(rs.getString("validation_state")), errors,
                createdBy == null ? null : new AccountId(createdBy), rs.getTimestamp("created_at").toInstant());
    }
}
