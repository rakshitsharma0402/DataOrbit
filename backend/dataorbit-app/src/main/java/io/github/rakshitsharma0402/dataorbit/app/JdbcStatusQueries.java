package io.github.rakshitsharma0402.dataorbit.app;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.ClassificationProvenance;
import io.github.rakshitsharma0402.dataorbit.status.DatasetNotDownloadableException;
import io.github.rakshitsharma0402.dataorbit.status.DatasetNotFoundException;
import io.github.rakshitsharma0402.dataorbit.status.DatasetStatus;
import io.github.rakshitsharma0402.dataorbit.status.DatasetView;
import io.github.rakshitsharma0402.dataorbit.status.Disposition;
import io.github.rakshitsharma0402.dataorbit.status.JobState;
import io.github.rakshitsharma0402.dataorbit.status.ObjectLocation;
import io.github.rakshitsharma0402.dataorbit.status.Page;
import io.github.rakshitsharma0402.dataorbit.status.PageRequest;
import io.github.rakshitsharma0402.dataorbit.status.ProcessingEvent;
import io.github.rakshitsharma0402.dataorbit.status.ProcessingJob;
import io.github.rakshitsharma0402.dataorbit.status.RetentionTier;
import io.github.rakshitsharma0402.dataorbit.status.StatusQueries;
import io.github.rakshitsharma0402.dataorbit.status.StoredDataset;
import io.github.rakshitsharma0402.dataorbit.status.UploadState;

/**
 * {@link StatusQueries} on PostgreSQL through JdbcClient (ADR-0001, handbook chapter 12). Each read
 * that combines several statements, such as a page and its total, runs in one read-only transaction
 * so the parts agree with each other.
 */
final class JdbcStatusQueries implements StatusQueries {

    private static final String DATASET_COLUMNS = """
            dataset_id, original_filename, safe_filename, declared_size_bytes, size_bytes, sha256, upload_state,
            disposition, storage_tier, quarantine_expires_at, created_at, updated_at""";

    private static final String JOB_COLUMNS = """
            job_id, dataset_id, state, owner_run_id, policy_id, classified_size_bytes, storage_tier,
            safe_diagnostic, created_at, updated_at, finished_at""";

    private final JdbcClient jdbc;
    private final TransactionTemplate readOnly;

    JdbcStatusQueries(JdbcClient jdbc, TransactionTemplate transaction) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.readOnly = new TransactionTemplate(Objects.requireNonNull(transaction.getTransactionManager(), "manager"));
        this.readOnly.setReadOnly(true);
    }

    @Override
    public Optional<DatasetStatus> status(UUID datasetId) {
        Objects.requireNonNull(datasetId, "datasetId");
        return jdbc.sql("""
                        SELECT d.dataset_id, d.upload_state, d.disposition, d.storage_tier,
                               j.job_id, j.state AS job_state, j.safe_diagnostic,
                               EXISTS (SELECT 1 FROM maintenance_tasks t
                                       WHERE t.dataset_id = d.dataset_id
                                         AND t.task_type = 'STAGING_CLEANUP'
                                         AND t.state <> 'COMPLETED') AS cleanup_pending
                        FROM datasets d
                        LEFT JOIN LATERAL (
                            SELECT job_id, state, safe_diagnostic
                            FROM processing_jobs
                            WHERE dataset_id = d.dataset_id
                            ORDER BY created_at DESC, job_id DESC
                            LIMIT 1) j ON true
                        WHERE d.dataset_id = :datasetId""")
                .param("datasetId", datasetId)
                .query(JdbcStatusQueries::datasetStatus)
                .optional();
    }

    @Override
    public Page<DatasetView> datasets(PageRequest page) {
        Objects.requireNonNull(page, "page");
        return readOnly.execute(status -> {
            long total = jdbc.sql("SELECT count(*) FROM datasets").query(Long.class).single();
            List<DatasetView> items = jdbc.sql("SELECT " + DATASET_COLUMNS
                            + " FROM datasets ORDER BY created_at DESC, dataset_id DESC LIMIT :limit OFFSET :offset")
                    .param("limit", page.size())
                    .param("offset", page.offset())
                    .query(JdbcStatusQueries::datasetView)
                    .list();
            return new Page<>(items, page.page(), page.size(), total);
        });
    }

    @Override
    public Optional<DatasetView> dataset(UUID datasetId) {
        Objects.requireNonNull(datasetId, "datasetId");
        return jdbc.sql("SELECT " + DATASET_COLUMNS + " FROM datasets WHERE dataset_id = :datasetId")
                .param("datasetId", datasetId)
                .query(JdbcStatusQueries::datasetView)
                .optional();
    }

    @Override
    public Page<ProcessingJob> jobs(UUID datasetId, PageRequest page) {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(page, "page");
        return readOnly.execute(status -> {
            requireDataset(datasetId);
            long total = jdbc.sql("SELECT count(*) FROM processing_jobs WHERE dataset_id = :datasetId")
                    .param("datasetId", datasetId).query(Long.class).single();
            List<ProcessingJob> items = jdbc.sql("SELECT " + JOB_COLUMNS + """
                             FROM processing_jobs WHERE dataset_id = :datasetId
                            ORDER BY created_at, job_id LIMIT :limit OFFSET :offset""")
                    .param("datasetId", datasetId)
                    .param("limit", page.size())
                    .param("offset", page.offset())
                    .query(JdbcStatusQueries::processingJob)
                    .list();
            return new Page<>(items, page.page(), page.size(), total);
        });
    }

    @Override
    public Page<ProcessingEvent> events(UUID datasetId, PageRequest page) {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(page, "page");
        return readOnly.execute(status -> {
            requireDataset(datasetId);
            long total = jdbc.sql("SELECT count(*) FROM processing_events WHERE dataset_id = :datasetId")
                    .param("datasetId", datasetId).query(Long.class).single();
            List<ProcessingEvent> items = jdbc.sql("""
                            SELECT event_id, event_sequence, dataset_id, job_id, event_type, occurred_at, payload::text
                            FROM processing_events WHERE dataset_id = :datasetId
                            ORDER BY event_sequence LIMIT :limit OFFSET :offset""")
                    .param("datasetId", datasetId)
                    .param("limit", page.size())
                    .param("offset", page.offset())
                    .query((row, n) -> new ProcessingEvent(
                            row.getObject("event_id", UUID.class),
                            row.getLong("event_sequence"),
                            row.getObject("dataset_id", UUID.class),
                            row.getObject("job_id", UUID.class),
                            row.getString("event_type"),
                            instant(row, "occurred_at"),
                            row.getString("payload")))
                    .list();
            return new Page<>(items, page.page(), page.size(), total);
        });
    }

    @Override
    public StoredDataset storedDataset(UUID datasetId) {
        Objects.requireNonNull(datasetId, "datasetId");
        return jdbc.sql("""
                        SELECT disposition, retained_provider, retained_object_key, safe_filename, size_bytes, sha256
                        FROM datasets WHERE dataset_id = :datasetId""")
                .param("datasetId", datasetId)
                .query((row, n) -> {
                    if (!Disposition.STORED.name().equals(row.getString("disposition"))) {
                        throw new DatasetNotDownloadableException(datasetId);
                    }
                    return new StoredDataset(datasetId,
                            new ObjectLocation(row.getString("retained_provider"), row.getString("retained_object_key")),
                            row.getString("safe_filename"), row.getLong("size_bytes"), row.getString("sha256"));
                })
                .optional()
                .orElseThrow(() -> new DatasetNotFoundException(datasetId));
    }

    private void requireDataset(UUID datasetId) {
        boolean exists = jdbc.sql("SELECT EXISTS (SELECT 1 FROM datasets WHERE dataset_id = :datasetId)")
                .param("datasetId", datasetId).query(Boolean.class).single();
        if (!exists) {
            throw new DatasetNotFoundException(datasetId);
        }
    }

    private static DatasetStatus datasetStatus(ResultSet row, int n) throws SQLException {
        UploadState upload = UploadState.valueOf(row.getString("upload_state"));
        String jobStateName = row.getString("job_state");
        JobState jobState = jobStateName == null ? null : JobState.valueOf(jobStateName);
        String lastError = null;
        if (jobState == JobState.FAILED) {
            lastError = row.getString("safe_diagnostic");
        } else if (jobState == null && upload == UploadState.RECOVERY_REQUIRED) {
            lastError = DatasetStatus.UPLOAD_RECOVERY_REQUIRED;
        }
        return new DatasetStatus(
                row.getObject("dataset_id", UUID.class),
                upload,
                Disposition.valueOf(row.getString("disposition")),
                row.getObject("job_id", UUID.class),
                jobState,
                tier(row.getString("storage_tier")),
                jobState == null ? null : DatasetStatus.stepFor(jobState),
                lastError,
                row.getBoolean("cleanup_pending"));
    }

    private static DatasetView datasetView(ResultSet row, int n) throws SQLException {
        return new DatasetView(
                row.getObject("dataset_id", UUID.class),
                row.getString("original_filename"),
                row.getString("safe_filename"),
                row.getLong("declared_size_bytes"),
                row.getObject("size_bytes", Long.class),
                row.getString("sha256"),
                UploadState.valueOf(row.getString("upload_state")),
                Disposition.valueOf(row.getString("disposition")),
                tier(row.getString("storage_tier")),
                optionalInstant(row, "quarantine_expires_at"),
                instant(row, "created_at"),
                instant(row, "updated_at"));
    }

    private static ProcessingJob processingJob(ResultSet row, int n) throws SQLException {
        UUID policyId = row.getObject("policy_id", UUID.class);
        return new ProcessingJob(
                row.getObject("job_id", UUID.class),
                row.getObject("dataset_id", UUID.class),
                JobState.valueOf(row.getString("state")),
                new ApplicationRunId(row.getObject("owner_run_id", UUID.class)),
                policyId == null ? null : new ClassificationProvenance(policyId, row.getLong("classified_size_bytes"),
                        RetentionTier.valueOf(row.getString("storage_tier"))),
                row.getString("safe_diagnostic"),
                instant(row, "created_at"),
                instant(row, "updated_at"),
                optionalInstant(row, "finished_at"));
    }

    private static RetentionTier tier(String value) {
        return value == null ? null : RetentionTier.valueOf(value);
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static Instant optionalInstant(ResultSet row, String column) throws SQLException {
        OffsetDateTime value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
