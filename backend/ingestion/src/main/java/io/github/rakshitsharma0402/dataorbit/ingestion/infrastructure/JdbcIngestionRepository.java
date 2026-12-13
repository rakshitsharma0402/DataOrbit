package io.github.rakshitsharma0402.dataorbit.ingestion.infrastructure;

import io.github.rakshitsharma0402.dataorbit.formats.api.FormatIssue;
import io.github.rakshitsharma0402.dataorbit.formats.api.IssueSeverity;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.Disposition;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionView;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.UploadState;
import io.github.rakshitsharma0402.dataorbit.ingestion.application.IngestionRecord;
import io.github.rakshitsharma0402.dataorbit.ingestion.application.IngestionRepository;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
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
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Ingestion requests with JdbcClient (ADR-0001). Only {@code ingestion_} tables. */
public final class JdbcIngestionRepository implements IngestionRepository {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String COLUMNS = """
            request_id, workspace_id, connector_id, target_asset_id, target_asset_name, new_asset_id,
            original_filename, declared_size_bytes, declared_format_id, format_options::text AS format_options,
            upload_state, upload_attempt_id, upload_owner_run_id, staged_provider, staged_object_key, size_bytes,
            sha256, disposition, job_id, result_version_id, quarantine_provider, quarantine_object_key,
            quarantine_expires_at, validation_report::text AS validation_report, created_at, updated_at""";

    private final JdbcClient jdbc;

    public JdbcIngestionRepository(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public void insert(NewRequest request) {
        jdbc.sql("""
                INSERT INTO ingestion_requests (request_id, workspace_id, connector_id, target_asset_id,
                    target_asset_name, new_asset_id, original_filename, declared_size_bytes, declared_format_id,
                    format_options, upload_state, disposition, created_by, created_at, updated_at)
                VALUES (:id, :workspace, :connector, :target, :name, :newAsset, :filename, :declared, :format,
                    CAST(:options AS jsonb), 'INITIALIZED', 'NONE', :createdBy, :now, :now)
                """)
                .param("id", request.requestId())
                .param("workspace", request.workspaceId().value())
                .param("connector", request.connectorId())
                .param("target", request.targetAssetId() == null ? null : request.targetAssetId().value())
                .param("name", request.targetAssetName())
                .param("newAsset", request.newAssetId() == null ? null : request.newAssetId().value())
                .param("filename", request.originalFilename())
                .param("declared", request.declaredSizeBytes())
                .param("format", request.formatId())
                .param("options", JSON.writeValueAsString(new TreeMap<>(request.formatOptions())))
                .param("createdBy", request.createdBy() == null ? null : request.createdBy().value())
                .param("now", Timestamp.from(request.now()))
                .update();
    }

    @Override
    public Optional<IngestionRecord> find(WorkspaceId workspaceId, UUID requestId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM ingestion_requests WHERE workspace_id = :workspace AND request_id = :id")
                .param("workspace", workspaceId.value())
                .param("id", requestId)
                .query(JdbcIngestionRepository::record)
                .optional();
    }

    @Override
    public Optional<IngestionRecord> lock(WorkspaceId workspaceId, UUID requestId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM ingestion_requests WHERE workspace_id = :workspace"
                        + " AND request_id = :id FOR UPDATE")
                .param("workspace", workspaceId.value())
                .param("id", requestId)
                .query(JdbcIngestionRepository::record)
                .optional();
    }

    @Override
    public Page<IngestionRecord> list(WorkspaceId workspaceId, UploadState uploadState, PageRequest page) {
        String filter = " WHERE workspace_id = :workspace" + (uploadState == null ? "" : " AND upload_state = :state");
        List<IngestionRecord> items = jdbc.sql("SELECT " + COLUMNS + " FROM ingestion_requests" + filter
                        + " ORDER BY created_at DESC, request_id LIMIT :limit OFFSET :offset")
                .param("workspace", workspaceId.value())
                .param("state", uploadState == null ? null : uploadState.name())
                .param("limit", page.size())
                .param("offset", page.offset())
                .query(JdbcIngestionRepository::record)
                .list();
        long total = jdbc.sql("SELECT count(*) FROM ingestion_requests" + filter)
                .param("workspace", workspaceId.value())
                .param("state", uploadState == null ? null : uploadState.name())
                .query(Long.class)
                .single();
        return Page.of(items, page, total);
    }

    @Override
    public boolean claimUpload(WorkspaceId workspaceId, UUID requestId, UUID attemptId, UUID ownerRunId, Instant now) {
        return jdbc.sql("""
                UPDATE ingestion_requests
                SET upload_state = 'UPLOADING', upload_attempt_id = :attempt, upload_owner_run_id = :owner, updated_at = :now
                WHERE workspace_id = :workspace AND request_id = :id AND upload_state = 'INITIALIZED'
                """)
                .param("attempt", attemptId)
                .param("owner", ownerRunId)
                .param("now", Timestamp.from(now))
                .param("workspace", workspaceId.value())
                .param("id", requestId)
                .update() == 1;
    }

    @Override
    public boolean releaseUpload(WorkspaceId workspaceId, UUID requestId, UUID attemptId, UUID ownerRunId, Instant now) {
        return jdbc.sql("""
                UPDATE ingestion_requests
                SET upload_state = 'INITIALIZED', upload_attempt_id = NULL, upload_owner_run_id = NULL, updated_at = :now
                WHERE workspace_id = :workspace AND request_id = :id AND upload_state = 'UPLOADING'
                  AND upload_attempt_id = :attempt AND upload_owner_run_id = :owner
                """)
                .param("now", Timestamp.from(now))
                .param("workspace", workspaceId.value())
                .param("id", requestId)
                .param("attempt", attemptId)
                .param("owner", ownerRunId)
                .update() == 1;
    }

    @Override
    public boolean releaseRecoveryRequired(WorkspaceId workspaceId, UUID requestId, UUID attemptId, Instant now) {
        return jdbc.sql("""
                UPDATE ingestion_requests
                SET upload_state = 'INITIALIZED', upload_attempt_id = NULL, upload_owner_run_id = NULL, updated_at = :now
                WHERE workspace_id = :workspace AND request_id = :id AND upload_state = 'RECOVERY_REQUIRED'
                  AND upload_attempt_id = :attempt
                """)
                .param("now", Timestamp.from(now))
                .param("workspace", workspaceId.value())
                .param("id", requestId)
                .param("attempt", attemptId)
                .update() == 1;
    }

    @Override
    public boolean markUploadRecoveryRequired(WorkspaceId workspaceId, UUID requestId, UUID attemptId, UUID ownerRunId,
            Instant now) {
        return jdbc.sql("""
                UPDATE ingestion_requests
                SET upload_state = 'RECOVERY_REQUIRED', upload_owner_run_id = NULL, updated_at = :now
                WHERE workspace_id = :workspace AND request_id = :id AND upload_state = 'UPLOADING'
                  AND upload_attempt_id = :attempt AND upload_owner_run_id = :owner
                """)
                .param("now", Timestamp.from(now))
                .param("workspace", workspaceId.value())
                .param("id", requestId)
                .param("attempt", attemptId)
                .param("owner", ownerRunId)
                .update() == 1;
    }

    @Override
    public boolean commitStaged(WorkspaceId workspaceId, UUID requestId, UUID attemptId, UUID ownerRunId,
            StorageReference staged, long sizeBytes, String sha256, Instant now) {
        return jdbc.sql("""
                UPDATE ingestion_requests
                SET upload_state = 'STAGED', upload_owner_run_id = NULL, staged_provider = :provider,
                    staged_object_key = :key, size_bytes = :size, sha256 = :sha, updated_at = :now
                WHERE workspace_id = :workspace AND request_id = :id AND upload_state = 'UPLOADING'
                  AND upload_attempt_id = :attempt AND upload_owner_run_id = :owner
                """)
                .param("provider", staged.provider())
                .param("key", staged.objectKey())
                .param("size", sizeBytes)
                .param("sha", sha256)
                .param("now", Timestamp.from(now))
                .param("workspace", workspaceId.value())
                .param("id", requestId)
                .param("attempt", attemptId)
                .param("owner", ownerRunId)
                .update() == 1;
    }

    @Override
    public boolean attachJob(WorkspaceId workspaceId, UUID requestId, JobId jobId, Instant now) {
        return jdbc.sql("""
                UPDATE ingestion_requests SET job_id = :job, updated_at = :now
                WHERE workspace_id = :workspace AND request_id = :id AND upload_state = 'STAGED' AND disposition = 'NONE'
                """)
                .param("job", jobId.value())
                .param("now", Timestamp.from(now))
                .param("workspace", workspaceId.value())
                .param("id", requestId)
                .update() == 1;
    }

    @Override
    public boolean markRegistered(WorkspaceId workspaceId, UUID requestId, JobId jobId, AssetVersionId versionId,
            Instant now) {
        return jdbc.sql("""
                UPDATE ingestion_requests SET disposition = 'REGISTERED', result_version_id = :version, updated_at = :now
                WHERE workspace_id = :workspace AND request_id = :id AND disposition = 'NONE' AND job_id = :job
                """)
                .param("version", versionId.value())
                .param("now", Timestamp.from(now))
                .param("workspace", workspaceId.value())
                .param("id", requestId)
                .param("job", jobId.value())
                .update() == 1;
    }

    @Override
    public boolean markQuarantined(WorkspaceId workspaceId, UUID requestId, JobId jobId, StorageReference quarantine,
            Instant expiresAt, List<FormatIssue> issues, boolean issuesTruncated, Instant now) {
        Map<String, Object> report = new LinkedHashMap<>();
        List<Map<String, Object>> list = new ArrayList<>();
        for (FormatIssue issue : issues) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("code", issue.code());
            item.put("severity", issue.severity().name());
            item.put("message", issue.message());
            item.put("lineNumber", issue.lineNumber());
            list.add(item);
        }
        report.put("issues", list);
        report.put("issuesTruncated", issuesTruncated);
        return jdbc.sql("""
                UPDATE ingestion_requests
                SET disposition = 'QUARANTINED', quarantine_provider = :provider, quarantine_object_key = :key,
                    quarantine_expires_at = :expires, validation_report = CAST(:report AS jsonb), updated_at = :now
                WHERE workspace_id = :workspace AND request_id = :id AND disposition = 'NONE' AND job_id = :job
                """)
                .param("provider", quarantine.provider())
                .param("key", quarantine.objectKey())
                .param("expires", Timestamp.from(expiresAt))
                .param("report", JSON.writeValueAsString(report))
                .param("now", Timestamp.from(now))
                .param("workspace", workspaceId.value())
                .param("id", requestId)
                .param("job", jobId.value())
                .update() == 1;
    }

    @Override
    public boolean markExpired(WorkspaceId workspaceId, UUID requestId, StorageReference quarantine, Instant now) {
        return jdbc.sql("""
                UPDATE ingestion_requests
                SET disposition = 'EXPIRED', quarantine_provider = NULL, quarantine_object_key = NULL, updated_at = :now
                WHERE workspace_id = :workspace AND request_id = :id AND disposition = 'QUARANTINED'
                  AND quarantine_provider = :provider AND quarantine_object_key = :key
                """)
                .param("now", Timestamp.from(now))
                .param("workspace", workspaceId.value())
                .param("id", requestId)
                .param("provider", quarantine.provider())
                .param("key", quarantine.objectKey())
                .update() == 1;
    }

    @Override
    public List<IngestionRecord> uploadsOwnedByOtherRuns(UUID currentRunId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM ingestion_requests WHERE upload_state = 'UPLOADING'"
                        + " AND upload_owner_run_id <> :run ORDER BY created_at")
                .param("run", currentRunId)
                .query(JdbcIngestionRepository::record)
                .list();
    }

    private static IngestionRecord record(ResultSet rs, int row) throws SQLException {
        UUID target = rs.getObject("target_asset_id", UUID.class);
        UUID newAsset = rs.getObject("new_asset_id", UUID.class);
        UUID job = rs.getObject("job_id", UUID.class);
        UUID version = rs.getObject("result_version_id", UUID.class);
        Timestamp expires = rs.getTimestamp("quarantine_expires_at");
        List<FormatIssue> issues = new ArrayList<>();
        boolean truncated = false;
        String report = rs.getString("validation_report");
        if (report != null) {
            JsonNode node = JSON.readTree(report);
            truncated = node.path("issuesTruncated").asBoolean(false);
            for (JsonNode issue : node.path("issues")) {
                JsonNode line = issue.path("lineNumber");
                issues.add(new FormatIssue(issue.path("code").asString(),
                        IssueSeverity.valueOf(issue.path("severity").asString()), issue.path("message").asString(),
                        line.isNumber() ? line.asLong() : null));
            }
        }
        Map<String, String> options = JSON.readValue(rs.getString("format_options"), new TypeReference<Map<String, String>>() { });
        IngestionView view = new IngestionView(
                rs.getObject("request_id", UUID.class),
                new WorkspaceId(rs.getObject("workspace_id", UUID.class)),
                rs.getString("connector_id"),
                new AssetId(target != null ? target : newAsset),
                target == null,
                rs.getString("target_asset_name"),
                rs.getString("original_filename"),
                (Long) rs.getObject("declared_size_bytes"),
                rs.getString("declared_format_id"),
                options,
                UploadState.valueOf(rs.getString("upload_state")),
                (Long) rs.getObject("size_bytes"),
                rs.getString("sha256"),
                Disposition.valueOf(rs.getString("disposition")),
                job == null ? null : new JobId(job),
                version == null ? null : new AssetVersionId(version),
                expires == null ? null : expires.toInstant(),
                issues,
                truncated,
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
        return new IngestionRecord(view, rs.getObject("upload_attempt_id", UUID.class),
                rs.getObject("upload_owner_run_id", UUID.class),
                reference(rs.getString("staged_provider"), rs.getString("staged_object_key")),
                reference(rs.getString("quarantine_provider"), rs.getString("quarantine_object_key")));
    }

    private static StorageReference reference(String provider, String key) {
        return provider == null ? null : new StorageReference(provider, key);
    }
}
