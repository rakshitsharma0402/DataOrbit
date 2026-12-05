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

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.ClassificationProvenance;
import io.github.rakshitsharma0402.dataorbit.status.DatasetNotFoundException;
import io.github.rakshitsharma0402.dataorbit.status.JobClaim;
import io.github.rakshitsharma0402.dataorbit.status.JobCommands;
import io.github.rakshitsharma0402.dataorbit.status.JobConflictException;
import io.github.rakshitsharma0402.dataorbit.status.JobState;
import io.github.rakshitsharma0402.dataorbit.status.ProcessingJob;
import io.github.rakshitsharma0402.dataorbit.status.RetentionTier;
import io.github.rakshitsharma0402.dataorbit.status.VerifiedCopy;

/**
 * {@link JobCommands} on PostgreSQL through JdbcClient (ADR-0001, handbook chapters 11 and 13).
 *
 * <p>The claim locks the dataset row ({@code SELECT ... FOR UPDATE}) before it checks eligibility,
 * so concurrent claims for one dataset run one after another and each sees the jobs the earlier ones
 * committed. The partial unique index {@code one_active_job_per_dataset} stays as a second line of
 * defense: if it ever fires, the claim is reported as a conflict, not a server error.
 *
 * <p>Every later state change is a conditional {@code UPDATE} naming the job, its dataset, expected
 * state and run owner, and must change exactly one row. Its event, named {@code JOB_<state>}, is
 * inserted in the same transaction (DB-02); payloads hold IDs, state names, tiers and issue codes
 * only.
 *
 * <p>A final outcome commit runs four statements in one transaction: the fenced job completion, the
 * dataset's disposition (conditional on NONE and on the staged size and SHA-256 matching the copy),
 * the completion event and the maintenance tasks. Any failure rolls all of them back (DB-01).
 */
final class JdbcJobCommands implements JobCommands {

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;

    JdbcJobCommands(JdbcClient jdbc, TransactionTemplate transaction, Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.transaction = Objects.requireNonNull(transaction, "transaction");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void claim(JobClaim claim) {
        Objects.requireNonNull(claim, "claim");
        try {
            inTransaction(now -> {
                lockDataset(claim);
                int inserted = jdbc.sql("""
                                INSERT INTO processing_jobs (job_id, dataset_id, state, owner_run_id, created_at, updated_at)
                                SELECT :jobId, d.dataset_id, 'PENDING', :ownerRunId, :now, :now
                                FROM datasets d
                                WHERE d.dataset_id = :datasetId
                                  AND d.upload_state = 'STAGED'
                                  AND d.disposition = 'NONE'
                                  AND NOT EXISTS (SELECT 1 FROM processing_jobs j WHERE j.dataset_id = d.dataset_id)""")
                        .param("jobId", claim.jobId())
                        .param("ownerRunId", claim.owner().value())
                        .param("now", now)
                        .param("datasetId", claim.datasetId())
                        .update();
                if (inserted != 1) {
                    throw new JobConflictException(claim.datasetId());
                }
                event(claim, "JOB_CLAIMED", "{\"ownerRunId\":\"" + claim.owner().value() + "\"}", now);
            });
        } catch (DuplicateKeyException activeJobExists) {
            throw new JobConflictException(claim.datasetId());
        }
    }

    @Override
    public void claimRetry(JobClaim claim) {
        Objects.requireNonNull(claim, "claim");
        try {
            inTransaction(now -> {
                lockDataset(claim);
                int inserted = jdbc.sql("""
                                INSERT INTO processing_jobs (job_id, dataset_id, state, owner_run_id, created_at, updated_at)
                                SELECT :jobId, d.dataset_id, 'PENDING', :ownerRunId, :now, :now
                                FROM datasets d
                                WHERE d.dataset_id = :datasetId
                                  AND d.upload_state = 'STAGED'
                                  AND d.disposition = 'NONE'
                                  AND EXISTS (SELECT 1 FROM processing_jobs j WHERE j.dataset_id = d.dataset_id)
                                  AND NOT EXISTS (SELECT 1 FROM processing_jobs j
                                                  WHERE j.dataset_id = d.dataset_id
                                                    AND (j.state <> 'FAILED' OR j.retry_blocked))""")
                        .param("jobId", claim.jobId())
                        .param("ownerRunId", claim.owner().value())
                        .param("now", now)
                        .param("datasetId", claim.datasetId())
                        .update();
                if (inserted != 1) {
                    throw new JobConflictException(claim.datasetId());
                }
                event(claim, "JOB_CLAIMED", "{\"ownerRunId\":\"" + claim.owner().value() + "\",\"retry\":true}", now);
            });
        } catch (DuplicateKeyException activeJobExists) {
            throw new JobConflictException(claim.datasetId());
        }
    }

    @Override
    public List<ProcessingJob> findInterrupted(ApplicationRunId current) {
        Objects.requireNonNull(current, "current");
        return jdbc.sql("""
                        SELECT job_id, dataset_id, state, owner_run_id, policy_id, classified_size_bytes,
                               storage_tier, safe_diagnostic, created_at, updated_at, finished_at
                        FROM processing_jobs
                        WHERE state IN ('PENDING', 'VALIDATING', 'CLASSIFYING', 'STORING', 'QUARANTINING')
                          AND owner_run_id <> :current
                        ORDER BY created_at, job_id""")
                .param("current", current.value())
                .query(JdbcJobCommands::processingJob)
                .list();
    }

    @Override
    public JobClaim takeOver(ProcessingJob interrupted, ApplicationRunId owner) {
        Objects.requireNonNull(interrupted, "interrupted");
        Objects.requireNonNull(owner, "owner");
        if (interrupted.state().isTerminal() || interrupted.owner().equals(owner)) {
            throw new IllegalArgumentException("only another run's active job can be taken over");
        }
        JobClaim previous = new JobClaim(interrupted.datasetId(), interrupted.jobId(), interrupted.owner());
        JobClaim taken = new JobClaim(interrupted.datasetId(), interrupted.jobId(), owner);
        inTransaction(now -> {
            int changed = jdbc.sql("""
                            UPDATE processing_jobs
                            SET owner_run_id = :owner, updated_at = :now
                            WHERE job_id = :jobId
                              AND dataset_id = :datasetId
                              AND state = :state
                              AND owner_run_id = :previousOwner""")
                    .param("owner", owner.value())
                    .param("now", now)
                    .param("jobId", interrupted.jobId())
                    .param("datasetId", interrupted.datasetId())
                    .param("state", interrupted.state().name())
                    .param("previousOwner", interrupted.owner().value())
                    .update();
            requireOneRow(changed, previous);
            event(taken, "JOB_RECONCILING", "{\"state\":\"" + interrupted.state().name()
                    + "\",\"previousOwnerRunId\":\"" + interrupted.owner().value() + "\",\"ownerRunId\":\""
                    + owner.value() + "\"}", now);
        });
        return taken;
    }

    @Override
    public void advance(JobClaim claim, JobState from, JobState to) {
        Objects.requireNonNull(claim, "claim");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (to.isTerminal() || !from.canMoveTo(to)) {
            throw new IllegalArgumentException("a job cannot advance from " + from + " to " + to);
        }
        inTransaction(now -> {
            int changed = jdbc.sql("""
                            UPDATE processing_jobs
                            SET state = :to, updated_at = :now
                            WHERE job_id = :jobId
                              AND dataset_id = :datasetId
                              AND state = :from
                              AND owner_run_id = :ownerRunId""")
                    .param("to", to.name())
                    .param("now", now)
                    .param("jobId", claim.jobId())
                    .param("datasetId", claim.datasetId())
                    .param("from", from.name())
                    .param("ownerRunId", claim.owner().value())
                    .update();
            requireOneRow(changed, claim);
            event(claim, "JOB_" + to.name(), "{\"from\":\"" + from.name() + "\"}", now);
        });
    }

    @Override
    public void fail(JobClaim claim, JobState from, String safeDiagnostic) {
        fail(claim, from, safeDiagnostic, false);
    }

    @Override
    public void failForReview(JobClaim claim, JobState from, String safeDiagnostic) {
        fail(claim, from, safeDiagnostic, true);
    }

    private void fail(JobClaim claim, JobState from, String safeDiagnostic, boolean blockRetry) {
        Objects.requireNonNull(claim, "claim");
        Objects.requireNonNull(from, "from");
        requireSafeDiagnostic(safeDiagnostic);
        if (!from.canMoveTo(JobState.FAILED)) {
            throw new IllegalArgumentException("a job cannot fail from " + from);
        }
        inTransaction(now -> {
            int changed = jdbc.sql("""
                            UPDATE processing_jobs
                            SET state = 'FAILED', safe_diagnostic = :diagnostic, retry_blocked = :blockRetry,
                                updated_at = :now, finished_at = :now
                            WHERE job_id = :jobId
                              AND dataset_id = :datasetId
                              AND state = :from
                              AND owner_run_id = :ownerRunId""")
                    .param("diagnostic", safeDiagnostic)
                    .param("blockRetry", blockRetry)
                    .param("now", now)
                    .param("jobId", claim.jobId())
                    .param("datasetId", claim.datasetId())
                    .param("from", from.name())
                    .param("ownerRunId", claim.owner().value())
                    .update();
            requireOneRow(changed, claim);
            event(claim, "JOB_FAILED", "{\"from\":\"" + from.name() + "\",\"retryBlocked\":" + blockRetry + "}", now);
        });
    }

    @Override
    public void recordClassification(JobClaim claim, ClassificationProvenance provenance) {
        Objects.requireNonNull(claim, "claim");
        Objects.requireNonNull(provenance, "provenance");
        inTransaction(now -> {
            int changed = jdbc.sql("""
                            UPDATE processing_jobs
                            SET state = 'STORING', policy_id = :policyId, classified_size_bytes = :sizeBytes,
                                storage_tier = :tier, classified_at = :now, updated_at = :now
                            WHERE job_id = :jobId
                              AND dataset_id = :datasetId
                              AND state = 'CLASSIFYING'
                              AND owner_run_id = :ownerRunId""")
                    .param("policyId", provenance.policyId())
                    .param("sizeBytes", provenance.sizeBytes())
                    .param("tier", provenance.tier().name())
                    .param("now", now)
                    .param("jobId", claim.jobId())
                    .param("datasetId", claim.datasetId())
                    .param("ownerRunId", claim.owner().value())
                    .update();
            requireOneRow(changed, claim);
            event(claim, "JOB_STORING", "{\"from\":\"CLASSIFYING\",\"tier\":\"" + provenance.tier().name()
                    + "\",\"classifiedSizeBytes\":" + provenance.sizeBytes() + ",\"policyId\":\""
                    + provenance.policyId() + "\"}", now);
        });
    }

    @Override
    public void commitStored(JobClaim claim, VerifiedCopy retained) {
        Objects.requireNonNull(claim, "claim");
        Objects.requireNonNull(retained, "retained");
        inTransaction(now -> {
            RetentionTier tier = completeJob(claim, JobState.STORING, now);
            int changed = jdbc.sql("""
                            UPDATE datasets
                            SET disposition = 'STORED', storage_tier = :tier, retained_provider = :provider,
                                retained_object_key = :objectKey, updated_at = :now
                            WHERE dataset_id = :datasetId
                              AND upload_state = 'STAGED'
                              AND disposition = 'NONE'
                              AND size_bytes = :sizeBytes
                              AND sha256 = :sha256""")
                    .param("tier", tier.name())
                    .param("provider", retained.location().provider())
                    .param("objectKey", retained.location().objectKey())
                    .param("now", now)
                    .param("datasetId", claim.datasetId())
                    .param("sizeBytes", retained.sizeBytes())
                    .param("sha256", retained.sha256())
                    .update();
            requireOneRow(changed, claim);
            event(claim, "JOB_COMPLETED", "{\"from\":\"STORING\",\"disposition\":\"STORED\",\"tier\":\""
                    + tier.name() + "\"}", now);
            stagingCleanupTask(claim, retained.sha256(), now);
        });
    }

    @Override
    public Instant commitQuarantined(JobClaim claim, VerifiedCopy quarantined, List<String> issueCodes) {
        Objects.requireNonNull(claim, "claim");
        Objects.requireNonNull(quarantined, "quarantined");
        List<String> codes = List.copyOf(issueCodes);
        for (String code : codes) {
            if (!code.matches("[A-Z][A-Z0-9_]{0,63}")) {
                throw new IllegalArgumentException("issue codes must be upper-case identifiers");
            }
        }
        OffsetDateTime now = now();
        OffsetDateTime expiresAt = now.plus(QUARANTINE_RETENTION);
        transaction.executeWithoutResult(status -> {
            completeJob(claim, JobState.QUARANTINING, now);
            int changed = jdbc.sql("""
                            UPDATE datasets
                            SET disposition = 'QUARANTINED', retained_provider = :provider,
                                retained_object_key = :objectKey, quarantine_expires_at = :expiresAt,
                                updated_at = :now
                            WHERE dataset_id = :datasetId
                              AND upload_state = 'STAGED'
                              AND disposition = 'NONE'
                              AND size_bytes = :sizeBytes
                              AND sha256 = :sha256""")
                    .param("provider", quarantined.location().provider())
                    .param("objectKey", quarantined.location().objectKey())
                    .param("expiresAt", expiresAt)
                    .param("now", now)
                    .param("datasetId", claim.datasetId())
                    .param("sizeBytes", quarantined.sizeBytes())
                    .param("sha256", quarantined.sha256())
                    .update();
            requireOneRow(changed, claim);
            event(claim, "JOB_COMPLETED", "{\"from\":\"QUARANTINING\",\"disposition\":\"QUARANTINED\","
                    + "\"issueCodes\":[" + String.join(",", codes.stream().distinct().map(c -> "\"" + c + "\"").toList())
                    + "],\"quarantineExpiresAt\":\"" + expiresAt.toInstant() + "\"}", now);
            stagingCleanupTask(claim, quarantined.sha256(), now);
            task(claim, "QUARANTINE_EXPIRY", quarantined.location().provider(), quarantined.location().objectKey(),
                    quarantined.sha256(), expiresAt, now);
        });
        return expiresAt.toInstant();
    }

    @Override
    public Optional<ProcessingJob> find(UUID jobId) {
        Objects.requireNonNull(jobId, "jobId");
        return jdbc.sql("""
                        SELECT job_id, dataset_id, state, owner_run_id, policy_id, classified_size_bytes,
                               storage_tier, safe_diagnostic, created_at, updated_at, finished_at
                        FROM processing_jobs
                        WHERE job_id = :jobId""")
                .param("jobId", jobId)
                .query(JdbcJobCommands::processingJob)
                .optional();
    }

    /** Locks the dataset row, so claims for one dataset run one after another. */
    private void lockDataset(JobClaim claim) {
        boolean exists = jdbc.sql("SELECT dataset_id FROM datasets WHERE dataset_id = :datasetId FOR UPDATE")
                .param("datasetId", claim.datasetId())
                .query(UUID.class)
                .optional()
                .isPresent();
        if (!exists) {
            throw new DatasetNotFoundException(claim.datasetId());
        }
    }

    /** Runs the work in one transaction with one timestamp; any exception rolls everything back. */
    private void inTransaction(Consumer<OffsetDateTime> work) {
        OffsetDateTime now = now();
        transaction.executeWithoutResult(status -> work.accept(now));
    }

    private OffsetDateTime now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }

    /** The fenced completion of an active job; returns the job's recorded tier, if any. */
    private RetentionTier completeJob(JobClaim claim, JobState from, OffsetDateTime now) {
        List<String> tiers = jdbc.sql("""
                        UPDATE processing_jobs
                        SET state = 'COMPLETED', updated_at = :now, finished_at = :now
                        WHERE job_id = :jobId
                          AND dataset_id = :datasetId
                          AND state = :from
                          AND owner_run_id = :ownerRunId
                        RETURNING coalesce(storage_tier, '')""")
                .param("now", now)
                .param("jobId", claim.jobId())
                .param("datasetId", claim.datasetId())
                .param("from", from.name())
                .param("ownerRunId", claim.owner().value())
                .query(String.class)
                .list();
        requireOneRow(tiers.size(), claim);
        String tier = tiers.getFirst();
        if (from == JobState.STORING && tier.isEmpty()) {
            throw new IllegalStateException("a STORING job has no recorded tier");
        }
        return tier.isEmpty() ? null : RetentionTier.valueOf(tier);
    }

    /** A PENDING cleanup task for the dataset's staged object, due now. */
    private void stagingCleanupTask(JobClaim claim, String sha256, OffsetDateTime now) {
        int inserted = jdbc.sql("""
                        INSERT INTO maintenance_tasks (task_id, dataset_id, task_type, state, target_provider,
                                                       target_object_key, expected_sha256, due_at, created_at, updated_at)
                        SELECT :taskId, dataset_id, 'STAGING_CLEANUP', 'PENDING', staged_provider, staged_object_key,
                               :sha256, :now, :now, :now
                        FROM datasets
                        WHERE dataset_id = :datasetId""")
                .param("taskId", UUID.randomUUID())
                .param("sha256", sha256)
                .param("now", now)
                .param("datasetId", claim.datasetId())
                .update();
        if (inserted != 1) {
            throw new IllegalStateException("creating the staging-cleanup task inserted " + inserted + " rows");
        }
    }

    private void task(JobClaim claim, String type, String provider, String objectKey, String sha256,
            OffsetDateTime dueAt, OffsetDateTime now) {
        jdbc.sql("""
                        INSERT INTO maintenance_tasks (task_id, dataset_id, task_type, state, target_provider,
                                                       target_object_key, expected_sha256, due_at, created_at, updated_at)
                        VALUES (:taskId, :datasetId, :type, 'PENDING', :provider, :objectKey, :sha256, :dueAt, :now, :now)""")
                .param("taskId", UUID.randomUUID())
                .param("datasetId", claim.datasetId())
                .param("type", type)
                .param("provider", provider)
                .param("objectKey", objectKey)
                .param("sha256", sha256)
                .param("dueAt", dueAt)
                .param("now", now)
                .update();
    }

    /** Exactly one changed row, or the command is classified and rolled back. */
    private void requireOneRow(int changed, JobClaim claim) {
        if (changed == 1) {
            return;
        }
        if (changed > 1) {
            throw new IllegalStateException("a job command changed " + changed + " rows");
        }
        boolean exists = jdbc.sql("SELECT EXISTS (SELECT 1 FROM datasets WHERE dataset_id = :datasetId)")
                .param("datasetId", claim.datasetId())
                .query(Boolean.class)
                .single();
        throw exists ? new JobConflictException(claim.datasetId()) : new DatasetNotFoundException(claim.datasetId());
    }

    private void event(JobClaim claim, String type, String payload, OffsetDateTime now) {
        jdbc.sql("""
                        INSERT INTO processing_events (event_id, dataset_id, job_id, event_type, occurred_at, payload)
                        VALUES (:eventId, :datasetId, :jobId, :type, :now, CAST(:payload AS jsonb))""")
                .param("eventId", UUID.randomUUID())
                .param("datasetId", claim.datasetId())
                .param("jobId", claim.jobId())
                .param("type", type)
                .param("now", now)
                .param("payload", payload)
                .update();
    }

    private static void requireSafeDiagnostic(String diagnostic) {
        Objects.requireNonNull(diagnostic, "safeDiagnostic");
        if (diagnostic.isBlank() || diagnostic.length() > MAX_SAFE_DIAGNOSTIC_LENGTH
                || diagnostic.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException(
                    "safeDiagnostic must be 1 to 1000 characters of text without control characters");
        }
    }

    private static ProcessingJob processingJob(ResultSet row, int rowNumber) throws SQLException {
        OffsetDateTime finishedAt = row.getObject("finished_at", OffsetDateTime.class);
        UUID policyId = row.getObject("policy_id", UUID.class);
        ClassificationProvenance provenance = policyId == null
                ? null
                : new ClassificationProvenance(policyId, row.getLong("classified_size_bytes"),
                        RetentionTier.valueOf(row.getString("storage_tier")));
        return new ProcessingJob(
                row.getObject("job_id", UUID.class),
                row.getObject("dataset_id", UUID.class),
                JobState.valueOf(row.getString("state")),
                new ApplicationRunId(row.getObject("owner_run_id", UUID.class)),
                provenance,
                row.getString("safe_diagnostic"),
                instant(row, "created_at"),
                instant(row, "updated_at"),
                finishedAt == null ? null : finishedAt.toInstant());
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class).toInstant();
    }
}
