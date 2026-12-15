package io.github.rakshitsharma0402.dataorbit.delivery.infrastructure;

import io.github.rakshitsharma0402.dataorbit.delivery.api.ExportDestination;
import io.github.rakshitsharma0402.dataorbit.delivery.api.ExportState;
import io.github.rakshitsharma0402.dataorbit.delivery.api.ExportView;
import io.github.rakshitsharma0402.dataorbit.delivery.application.ExportRepository;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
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
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Exports with JdbcClient (ADR-0001). Only {@code delivery_} tables. */
public final class JdbcExportRepository implements ExportRepository {

    private static final String COLUMNS = """
            export_id, workspace_id, version_id, destination, filename, state, job_id, size_bytes, sha256,
            failure_code, created_by, created_at, finished_at""";

    private final JdbcClient jdbc;

    public JdbcExportRepository(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public void insert(ExportView export) {
        jdbc.sql("""
                INSERT INTO delivery_exports (export_id, workspace_id, version_id, destination, filename, state, job_id,
                                              created_by, created_at)
                VALUES (:id, :workspace, :version, :destination, :filename, 'REQUESTED', :job, :by, :at)
                """)
                .param("id", export.exportId())
                .param("workspace", export.workspaceId().value())
                .param("version", export.versionId().value())
                .param("destination", export.destination().name())
                .param("filename", export.filename())
                .param("job", export.jobId().value())
                .param("by", export.createdBy() == null ? null : export.createdBy().value())
                .param("at", Timestamp.from(export.createdAt()))
                .update();
    }

    @Override
    public Optional<ExportView> find(WorkspaceId workspaceId, UUID exportId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM delivery_exports WHERE workspace_id = :workspace AND export_id = :id")
                .param("workspace", workspaceId.value())
                .param("id", exportId)
                .query((rs, n) -> export(rs))
                .optional();
    }

    @Override
    public Optional<ExportView> findByJob(JobId jobId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM delivery_exports WHERE job_id = :job")
                .param("job", jobId.value())
                .query((rs, n) -> export(rs))
                .optional();
    }

    @Override
    public Optional<StorageReference> reference(WorkspaceId workspaceId, UUID exportId) {
        return jdbc.sql("SELECT storage_provider, storage_object_key FROM delivery_exports"
                        + " WHERE workspace_id = :workspace AND export_id = :id AND state = 'COMPLETED'")
                .param("workspace", workspaceId.value())
                .param("id", exportId)
                .query((rs, n) -> new StorageReference(rs.getString(1), rs.getString(2)))
                .optional();
    }

    @Override
    public Page<ExportView> list(WorkspaceId workspaceId, AssetVersionId versionId, PageRequest page) {
        String where = " WHERE workspace_id = :workspace" + (versionId == null ? "" : " AND version_id = :version");
        JdbcClient.StatementSpec count = jdbc.sql("SELECT count(*) FROM delivery_exports" + where)
                .param("workspace", workspaceId.value());
        JdbcClient.StatementSpec items = jdbc.sql("SELECT " + COLUMNS + " FROM delivery_exports" + where
                        + " ORDER BY created_at DESC, export_id LIMIT :limit OFFSET :offset")
                .param("workspace", workspaceId.value())
                .param("limit", page.size())
                .param("offset", page.offset());
        if (versionId != null) {
            count = count.param("version", versionId.value());
            items = items.param("version", versionId.value());
        }
        long total = count.query(Long.class).single();
        List<ExportView> rows = items.query((rs, n) -> export(rs)).list();
        return Page.of(rows, page, total);
    }

    @Override
    public boolean complete(UUID exportId, StorageReference reference, long sizeBytes, String sha256, Instant at) {
        return jdbc.sql("""
                UPDATE delivery_exports
                SET state = 'COMPLETED', storage_provider = :provider, storage_object_key = :key, size_bytes = :size,
                    sha256 = :sha, finished_at = :at
                WHERE export_id = :id AND state = 'REQUESTED'
                """)
                .param("provider", reference.provider())
                .param("key", reference.objectKey())
                .param("size", sizeBytes)
                .param("sha", sha256)
                .param("at", Timestamp.from(at))
                .param("id", exportId)
                .update() == 1;
    }

    @Override
    public boolean fail(UUID exportId, String failureCode, Instant at) {
        return jdbc.sql("""
                UPDATE delivery_exports SET state = 'FAILED', failure_code = :code, finished_at = :at
                WHERE export_id = :id AND state = 'REQUESTED'
                """)
                .param("code", failureCode)
                .param("at", Timestamp.from(at))
                .param("id", exportId)
                .update() == 1;
    }

    private static ExportView export(ResultSet rs) throws SQLException {
        UUID by = rs.getObject("created_by", UUID.class);
        Timestamp finished = rs.getTimestamp("finished_at");
        long size = rs.getLong("size_bytes");
        Long sizeBytes = rs.wasNull() ? null : size;
        return new ExportView(rs.getObject("export_id", UUID.class),
                new WorkspaceId(rs.getObject("workspace_id", UUID.class)),
                new AssetVersionId(rs.getObject("version_id", UUID.class)),
                ExportDestination.valueOf(rs.getString("destination")), rs.getString("filename"),
                ExportState.valueOf(rs.getString("state")), new JobId(rs.getObject("job_id", UUID.class)), sizeBytes,
                rs.getString("sha256"), rs.getString("failure_code"), by == null ? null : new AccountId(by),
                rs.getTimestamp("created_at").toInstant(), finished == null ? null : finished.toInstant());
    }
}
