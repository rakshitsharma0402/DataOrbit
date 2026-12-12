package io.github.rakshitsharma0402.dataorbit.formats.infrastructure;

import io.github.rakshitsharma0402.dataorbit.formats.api.FieldType;
import io.github.rakshitsharma0402.dataorbit.formats.api.RegisteredSchema;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaChange;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaDescriptor;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaField;
import io.github.rakshitsharma0402.dataorbit.formats.application.SchemaRepository;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** {@code formats_schemas} and {@code formats_schema_changes} with plain SQL (ADR-0001). */
public final class JdbcSchemaRepository implements SchemaRepository {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SCHEMA_COLUMNS =
            "schema_id, workspace_id, format_id, fingerprint, definition::text AS definition, created_at";

    private final JdbcClient jdbc;

    public JdbcSchemaRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<RegisteredSchema> findByFingerprint(WorkspaceId workspaceId, String formatId, String fingerprint) {
        return jdbc.sql("SELECT " + SCHEMA_COLUMNS + " FROM formats_schemas"
                        + " WHERE workspace_id = ? AND format_id = ? AND fingerprint = ?")
                .params(workspaceId.value(), formatId, fingerprint)
                .query(JdbcSchemaRepository::schema).optional();
    }

    @Override
    public Optional<RegisteredSchema> find(WorkspaceId workspaceId, UUID schemaId) {
        return jdbc.sql("SELECT " + SCHEMA_COLUMNS + " FROM formats_schemas WHERE workspace_id = ? AND schema_id = ?")
                .params(workspaceId.value(), schemaId)
                .query(JdbcSchemaRepository::schema).optional();
    }

    @Override
    public boolean insertIfAbsent(RegisteredSchema schema, String definitionJson) {
        return jdbc.sql("INSERT INTO formats_schemas"
                        + " (schema_id, workspace_id, format_id, fingerprint, definition, column_count, created_at)"
                        + " VALUES (?, ?, ?, ?, ?::jsonb, ?, ?)"
                        + " ON CONFLICT (workspace_id, format_id, fingerprint) DO NOTHING")
                .params(schema.schemaId(), schema.workspaceId().value(), schema.formatId(), schema.fingerprint(),
                        definitionJson, schema.schema().fields().size(), Timestamp.from(schema.createdAt()))
                .update() == 1;
    }

    @Override
    public void insertChange(WorkspaceId workspaceId, SchemaChange change) {
        int rows = jdbc.sql("INSERT INTO formats_schema_changes (change_id, workspace_id, asset_id, from_version_id,"
                        + " to_version_id, from_schema_id, to_schema_id, summary, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)")
                .params(change.changeId(), workspaceId.value(), change.assetId(), change.fromVersionId(),
                        change.toVersionId(), change.fromSchemaId(), change.toSchemaId(),
                        JSON.writeValueAsString(change.summary()), Timestamp.from(change.createdAt()))
                .update();
        if (rows != 1) {
            throw new IllegalStateException("expected one schema change row, got " + rows);
        }
    }

    @Override
    public Optional<SchemaChange> changeTo(WorkspaceId workspaceId, UUID toVersionId) {
        return jdbc.sql("SELECT change_id, asset_id, from_version_id, to_version_id, from_schema_id, to_schema_id,"
                        + " summary::text AS summary, created_at FROM formats_schema_changes"
                        + " WHERE workspace_id = ? AND to_version_id = ?")
                .params(workspaceId.value(), toVersionId)
                .query((rs, n) -> new SchemaChange(rs.getObject("change_id", UUID.class),
                        rs.getObject("asset_id", UUID.class), rs.getObject("from_version_id", UUID.class),
                        rs.getObject("to_version_id", UUID.class), rs.getObject("from_schema_id", UUID.class),
                        rs.getObject("to_schema_id", UUID.class),
                        JSON.readValue(rs.getString("summary"), SchemaChange.Summary.class),
                        rs.getTimestamp("created_at").toInstant()))
                .optional();
    }

    private static RegisteredSchema schema(ResultSet rs, int row) throws SQLException {
        JsonNode definition = JSON.readTree(rs.getString("definition"));
        List<SchemaField> fields = new ArrayList<>();
        for (JsonNode field : definition.get("fields")) {
            fields.add(new SchemaField(field.get("name").asString(), FieldType.valueOf(field.get("type").asString()),
                    field.get("nullable").asBoolean()));
        }
        return new RegisteredSchema(rs.getObject("schema_id", UUID.class),
                new WorkspaceId(rs.getObject("workspace_id", UUID.class)), rs.getString("format_id"),
                rs.getString("fingerprint"), new SchemaDescriptor(fields), rs.getTimestamp("created_at").toInstant());
    }
}
