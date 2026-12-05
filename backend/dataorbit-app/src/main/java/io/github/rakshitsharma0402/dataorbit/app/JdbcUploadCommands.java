package io.github.rakshitsharma0402.dataorbit.app;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.DatasetNotFoundException;
import io.github.rakshitsharma0402.dataorbit.status.DatasetUpload;
import io.github.rakshitsharma0402.dataorbit.status.NewDataset;
import io.github.rakshitsharma0402.dataorbit.status.ObjectLocation;
import io.github.rakshitsharma0402.dataorbit.status.StagedUpload;
import io.github.rakshitsharma0402.dataorbit.status.UploadClaim;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;
import io.github.rakshitsharma0402.dataorbit.status.UploadConflictException;
import io.github.rakshitsharma0402.dataorbit.status.UploadState;

/**
 * {@link UploadCommands} on PostgreSQL through JdbcClient (ADR-0001, handbook chapters 07 and 13).
 *
 * <p>Each command is one short transaction holding no file I/O. A state change is a conditional
 * {@code UPDATE} whose {@code WHERE} names the dataset, the expected state and, after the claim, the
 * claim's attempt and run owner. Under concurrency PostgreSQL re-checks that condition against the
 * committed row, so only one claimant can change it. Anything but exactly one changed row rolls the
 * transaction back and is classified as not found or conflict. The matching processing event is
 * inserted in the same transaction (decision BB); its payload holds IDs, sizes and checksums only.
 */
final class JdbcUploadCommands implements UploadCommands {

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;

    JdbcUploadCommands(JdbcClient jdbc, TransactionTemplate transaction, Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.transaction = Objects.requireNonNull(transaction, "transaction");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void createInitialized(NewDataset dataset) {
        Objects.requireNonNull(dataset, "dataset");
        inTransaction(now -> {
            jdbc.sql("""
                            INSERT INTO datasets (dataset_id, original_filename, declared_size_bytes, upload_state,
                                                  created_at, updated_at)
                            VALUES (:datasetId, :filename, :declared, 'INITIALIZED', :now, :now)""")
                    .param("datasetId", dataset.datasetId())
                    .param("filename", dataset.originalFilename())
                    .param("declared", dataset.declaredSizeBytes())
                    .param("now", now)
                    .update();
            event(dataset.datasetId(), "DATASET_INITIALIZED",
                    "{\"declaredSizeBytes\":" + dataset.declaredSizeBytes() + "}", now);
        });
    }

    @Override
    public void claim(UploadClaim claim) {
        Objects.requireNonNull(claim, "claim");
        inTransaction(now -> {
            int changed = jdbc.sql("""
                            UPDATE datasets
                            SET upload_state = 'UPLOADING', upload_attempt_id = :attemptId,
                                upload_owner_run_id = :ownerRunId, updated_at = :now
                            WHERE dataset_id = :datasetId
                              AND upload_state = 'INITIALIZED'
                              AND upload_attempt_id IS NULL""")
                    .param("attemptId", claim.attemptId())
                    .param("ownerRunId", claim.owner().value())
                    .param("now", now)
                    .param("datasetId", claim.datasetId())
                    .update();
            requireOneRow(changed, claim.datasetId());
            event(claim.datasetId(), "UPLOAD_CLAIMED", "{\"attemptId\":\"" + claim.attemptId()
                    + "\",\"ownerRunId\":\"" + claim.owner().value() + "\"}", now);
        });
    }

    @Override
    public void commitStaged(UploadClaim claim, StagedUpload staged) {
        Objects.requireNonNull(claim, "claim");
        Objects.requireNonNull(staged, "staged");
        inTransaction(now -> {
            int changed = jdbc.sql("""
                            UPDATE datasets
                            SET upload_state = 'STAGED', staged_provider = :provider, staged_object_key = :objectKey,
                                safe_filename = :safeFilename, size_bytes = :sizeBytes, sha256 = :sha256,
                                updated_at = :now
                            WHERE dataset_id = :datasetId
                              AND upload_state = 'UPLOADING'
                              AND upload_attempt_id = :attemptId
                              AND upload_owner_run_id = :ownerRunId""")
                    .param("provider", staged.location().provider())
                    .param("objectKey", staged.location().objectKey())
                    .param("safeFilename", staged.safeFilename())
                    .param("sizeBytes", staged.sizeBytes())
                    .param("sha256", staged.sha256())
                    .param("now", now)
                    .param("datasetId", claim.datasetId())
                    .param("attemptId", claim.attemptId())
                    .param("ownerRunId", claim.owner().value())
                    .update();
            requireOneRow(changed, claim.datasetId());
            event(claim.datasetId(), "UPLOAD_STAGED", "{\"attemptId\":\"" + claim.attemptId()
                    + "\",\"sizeBytes\":" + staged.sizeBytes() + ",\"sha256\":\"" + staged.sha256() + "\"}", now);
        });
    }

    @Override
    public void release(UploadClaim claim) {
        Objects.requireNonNull(claim, "claim");
        inTransaction(now -> {
            int changed = jdbc.sql("""
                            UPDATE datasets
                            SET upload_state = 'INITIALIZED', upload_attempt_id = NULL, upload_owner_run_id = NULL,
                                updated_at = :now
                            WHERE dataset_id = :datasetId
                              AND upload_state = 'UPLOADING'
                              AND upload_attempt_id = :attemptId
                              AND upload_owner_run_id = :ownerRunId""")
                    .param("now", now)
                    .param("datasetId", claim.datasetId())
                    .param("attemptId", claim.attemptId())
                    .param("ownerRunId", claim.owner().value())
                    .update();
            requireOneRow(changed, claim.datasetId());
            event(claim.datasetId(), "UPLOAD_RELEASED", "{\"attemptId\":\"" + claim.attemptId() + "\"}", now);
        });
    }

    @Override
    public void markRecoveryRequired(UploadClaim claim) {
        Objects.requireNonNull(claim, "claim");
        inTransaction(now -> {
            int changed = jdbc.sql("""
                            UPDATE datasets
                            SET upload_state = 'RECOVERY_REQUIRED', updated_at = :now
                            WHERE dataset_id = :datasetId
                              AND upload_state = 'UPLOADING'
                              AND upload_attempt_id = :attemptId
                              AND upload_owner_run_id = :ownerRunId""")
                    .param("now", now)
                    .param("datasetId", claim.datasetId())
                    .param("attemptId", claim.attemptId())
                    .param("ownerRunId", claim.owner().value())
                    .update();
            requireOneRow(changed, claim.datasetId());
            event(claim.datasetId(), "UPLOAD_RECOVERY_REQUIRED", "{\"attemptId\":\"" + claim.attemptId() + "\"}", now);
        });
    }

    @Override
    public List<UploadClaim> findInterrupted(ApplicationRunId current) {
        Objects.requireNonNull(current, "current");
        return jdbc.sql("""
                        SELECT dataset_id, upload_attempt_id, upload_owner_run_id
                        FROM datasets
                        WHERE upload_state = 'UPLOADING'
                          AND upload_owner_run_id <> :current
                        ORDER BY created_at, dataset_id""")
                .param("current", current.value())
                .query((row, n) -> new UploadClaim(
                        row.getObject("dataset_id", UUID.class),
                        row.getObject("upload_attempt_id", UUID.class),
                        new ApplicationRunId(row.getObject("upload_owner_run_id", UUID.class))))
                .list();
    }

    @Override
    public Optional<DatasetUpload> find(UUID datasetId) {
        Objects.requireNonNull(datasetId, "datasetId");
        return jdbc.sql("""
                        SELECT dataset_id, original_filename, declared_size_bytes, upload_state, upload_attempt_id,
                               upload_owner_run_id, staged_provider, staged_object_key, safe_filename, size_bytes,
                               sha256, created_at, updated_at
                        FROM datasets
                        WHERE dataset_id = :datasetId""")
                .param("datasetId", datasetId)
                .query(JdbcUploadCommands::datasetUpload)
                .optional();
    }

    /** Runs the work in one transaction with one timestamp; any exception rolls everything back. */
    private void inTransaction(Consumer<OffsetDateTime> work) {
        OffsetDateTime now = clock.instant().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        transaction.executeWithoutResult(status -> work.accept(now));
    }

    /** Exactly one changed row, or the command is classified and rolled back (decision BC). */
    private void requireOneRow(int changed, UUID datasetId) {
        if (changed == 1) {
            return;
        }
        if (changed > 1) {
            throw new IllegalStateException("a dataset command changed " + changed + " rows");
        }
        boolean exists = jdbc.sql("SELECT EXISTS (SELECT 1 FROM datasets WHERE dataset_id = :datasetId)")
                .param("datasetId", datasetId)
                .query(Boolean.class)
                .single();
        throw exists ? new UploadConflictException(datasetId) : new DatasetNotFoundException(datasetId);
    }

    private void event(UUID datasetId, String type, String payload, OffsetDateTime now) {
        jdbc.sql("""
                        INSERT INTO processing_events (event_id, dataset_id, job_id, event_type, occurred_at, payload)
                        VALUES (:eventId, :datasetId, NULL, :type, :now, CAST(:payload AS jsonb))""")
                .param("eventId", UUID.randomUUID())
                .param("datasetId", datasetId)
                .param("type", type)
                .param("now", now)
                .param("payload", payload)
                .update();
    }

    private static DatasetUpload datasetUpload(ResultSet row, int rowNumber) throws SQLException {
        UUID owner = row.getObject("upload_owner_run_id", UUID.class);
        StagedUpload staged = row.getString("staged_object_key") == null
                ? null
                : new StagedUpload(
                        new ObjectLocation(row.getString("staged_provider"), row.getString("staged_object_key")),
                        row.getString("safe_filename"),
                        row.getLong("size_bytes"),
                        row.getString("sha256"));
        return new DatasetUpload(
                row.getObject("dataset_id", UUID.class),
                row.getString("original_filename"),
                row.getLong("declared_size_bytes"),
                UploadState.valueOf(row.getString("upload_state")),
                row.getObject("upload_attempt_id", UUID.class),
                owner == null ? null : new ApplicationRunId(owner),
                staged,
                instant(row, "created_at"),
                instant(row, "updated_at"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class).toInstant();
    }
}
