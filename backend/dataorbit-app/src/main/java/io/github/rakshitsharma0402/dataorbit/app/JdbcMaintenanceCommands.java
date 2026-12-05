package io.github.rakshitsharma0402.dataorbit.app;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.MaintenanceCommands;
import io.github.rakshitsharma0402.dataorbit.status.MaintenanceConflictException;
import io.github.rakshitsharma0402.dataorbit.status.MaintenanceTask;
import io.github.rakshitsharma0402.dataorbit.status.MaintenanceTaskType;
import io.github.rakshitsharma0402.dataorbit.status.ObjectLocation;

/**
 * {@link MaintenanceCommands} on PostgreSQL through JdbcClient (ADR-0001, handbook chapter 13).
 *
 * <p>A claim selects due tasks with {@code FOR UPDATE SKIP LOCKED} and marks them RUNNING in the same
 * statement, so two runners racing for the same work each get different tasks, never the same one.
 * Every outcome is a conditional update on the task, {@code RUNNING} and the run owner, required to
 * change exactly one row, and commits with a processing event (job ID {@code NULL}).
 */
final class JdbcMaintenanceCommands implements MaintenanceCommands {

    private static final String TASK_COLUMNS = """
            t.task_id, t.dataset_id, t.task_type, t.owner_run_id, t.target_provider, t.target_object_key,
            t.expected_sha256, t.attempt_count, d.retained_provider, d.retained_object_key, d.quarantine_expires_at,
            EXISTS (SELECT 1 FROM maintenance_tasks c
                    WHERE c.dataset_id = t.dataset_id
                      AND c.task_type = 'STAGING_CLEANUP'
                      AND c.state <> 'COMPLETED') AS staging_cleanup_open""";

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;

    JdbcMaintenanceCommands(JdbcClient jdbc, TransactionTemplate transaction) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.transaction = Objects.requireNonNull(transaction, "transaction");
    }

    @Override
    public List<MaintenanceTask> reclaimInterrupted(ApplicationRunId owner, Instant now) {
        Objects.requireNonNull(owner, "owner");
        OffsetDateTime at = at(now);
        return transaction.execute(status -> {
            List<UUID> ids = jdbc.sql("""
                            UPDATE maintenance_tasks
                            SET owner_run_id = :owner, attempt_count = attempt_count + 1, updated_at = :now
                            WHERE state = 'RUNNING' AND owner_run_id <> :owner
                            RETURNING task_id""")
                    .param("owner", owner.value())
                    .param("now", at)
                    .query(UUID.class)
                    .list();
            return tasks(ids, true);
        });
    }

    @Override
    public List<MaintenanceTask> claimDue(ApplicationRunId owner, Instant now, int limit) {
        Objects.requireNonNull(owner, "owner");
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        OffsetDateTime at = at(now);
        return transaction.execute(status -> {
            List<UUID> ids = jdbc.sql("""
                            UPDATE maintenance_tasks
                            SET state = 'RUNNING', owner_run_id = :owner, attempt_count = attempt_count + 1,
                                updated_at = :now
                            WHERE task_id IN (
                                SELECT task_id FROM maintenance_tasks
                                WHERE state IN ('PENDING', 'RETRY_PENDING') AND due_at <= :now
                                ORDER BY due_at, task_id
                                LIMIT :limit
                                FOR UPDATE SKIP LOCKED)
                            RETURNING task_id""")
                    .param("owner", owner.value())
                    .param("now", at)
                    .param("limit", limit)
                    .query(UUID.class)
                    .list();
            return tasks(ids, false);
        });
    }

    @Override
    public void completeStagingCleanup(MaintenanceTask task, Instant now) {
        requireType(task, MaintenanceTaskType.STAGING_CLEANUP);
        OffsetDateTime at = at(now);
        transaction.executeWithoutResult(status -> {
            finish(task, "COMPLETED", null, null, at);
            event(task, "STAGING_CLEANED", "{\"taskId\":\"" + task.taskId() + "\"}", at);
        });
    }

    @Override
    public void completeQuarantineExpiry(MaintenanceTask task, Instant now) {
        requireType(task, MaintenanceTaskType.QUARANTINE_EXPIRY);
        OffsetDateTime at = at(now);
        transaction.executeWithoutResult(status -> {
            finish(task, "COMPLETED", null, null, at);
            int changed = jdbc.sql("""
                            UPDATE datasets
                            SET disposition = 'EXPIRED', updated_at = :now
                            WHERE dataset_id = :datasetId
                              AND disposition = 'QUARANTINED'
                              AND retained_provider = :provider
                              AND retained_object_key = :objectKey
                              AND sha256 = :sha256
                              AND quarantine_expires_at <= :now""")
                    .param("now", at)
                    .param("datasetId", task.datasetId())
                    .param("provider", task.target().provider())
                    .param("objectKey", task.target().objectKey())
                    .param("sha256", task.expectedSha256())
                    .update();
            if (changed != 1) {
                throw new MaintenanceConflictException(task.taskId());
            }
            event(task, "QUARANTINE_EXPIRED", "{\"taskId\":\"" + task.taskId() + "\"}", at);
        });
    }

    @Override
    public void retryLater(MaintenanceTask task, String safeError, Instant dueAt, Instant now) {
        Objects.requireNonNull(task, "task");
        requireSafeError(safeError);
        OffsetDateTime at = at(now);
        OffsetDateTime due = at(dueAt);
        transaction.executeWithoutResult(status -> {
            finish(task, "RETRY_PENDING", safeError, due, at);
            event(task, "MAINTENANCE_RETRY_PENDING", "{\"taskId\":\"" + task.taskId() + "\",\"taskType\":\""
                    + task.type() + "\",\"dueAt\":\"" + due.toInstant() + "\"}", at);
        });
    }

    @Override
    public void block(MaintenanceTask task, String safeError, Instant now) {
        Objects.requireNonNull(task, "task");
        requireSafeError(safeError);
        OffsetDateTime at = at(now);
        transaction.executeWithoutResult(status -> {
            finish(task, "BLOCKED", safeError, null, at);
            event(task, "MAINTENANCE_BLOCKED",
                    "{\"taskId\":\"" + task.taskId() + "\",\"taskType\":\"" + task.type() + "\"}", at);
        });
    }

    /** The fenced end of a claim; {@code dueAt} {@code null} keeps the current due time. */
    private void finish(MaintenanceTask task, String state, String error, OffsetDateTime dueAt, OffsetDateTime now) {
        int changed = jdbc.sql("""
                        UPDATE maintenance_tasks
                        SET state = :state, last_error = CAST(:error AS text),
                            due_at = coalesce(CAST(:dueAt AS timestamptz), due_at), updated_at = :now
                        WHERE task_id = :taskId
                          AND dataset_id = :datasetId
                          AND state = 'RUNNING'
                          AND owner_run_id = :owner""")
                .param("state", state)
                .param("error", error)
                .param("dueAt", dueAt)
                .param("now", now)
                .param("taskId", task.taskId())
                .param("datasetId", task.datasetId())
                .param("owner", task.owner().value())
                .update();
        if (changed != 1) {
            throw new MaintenanceConflictException(task.taskId());
        }
    }

    private List<MaintenanceTask> tasks(List<UUID> ids, boolean resumed) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT " + TASK_COLUMNS + """
                         FROM maintenance_tasks t JOIN datasets d ON d.dataset_id = t.dataset_id
                        WHERE t.task_id IN (:ids)
                        ORDER BY t.due_at, t.task_id""")
                .param("ids", ids)
                .query((row, n) -> task(row, resumed))
                .list();
    }

    private void event(MaintenanceTask task, String type, String payload, OffsetDateTime now) {
        jdbc.sql("""
                        INSERT INTO processing_events (event_id, dataset_id, job_id, event_type, occurred_at, payload)
                        VALUES (:eventId, :datasetId, NULL, :type, :now, CAST(:payload AS jsonb))""")
                .param("eventId", UUID.randomUUID())
                .param("datasetId", task.datasetId())
                .param("type", type)
                .param("now", now)
                .param("payload", payload)
                .update();
    }

    private static MaintenanceTask task(ResultSet row, boolean resumed) throws SQLException {
        String retainedKey = row.getString("retained_object_key");
        OffsetDateTime expiresAt = row.getObject("quarantine_expires_at", OffsetDateTime.class);
        return new MaintenanceTask(
                row.getObject("task_id", UUID.class),
                row.getObject("dataset_id", UUID.class),
                MaintenanceTaskType.valueOf(row.getString("task_type")),
                new ApplicationRunId(row.getObject("owner_run_id", UUID.class)),
                new ObjectLocation(row.getString("target_provider"), row.getString("target_object_key")),
                row.getString("expected_sha256"),
                row.getInt("attempt_count"),
                retainedKey == null ? null : new ObjectLocation(row.getString("retained_provider"), retainedKey),
                expiresAt == null ? null : expiresAt.toInstant(),
                row.getBoolean("staging_cleanup_open"),
                resumed);
    }

    private static void requireType(MaintenanceTask task, MaintenanceTaskType type) {
        Objects.requireNonNull(task, "task");
        if (task.type() != type) {
            throw new IllegalArgumentException("task " + task.taskId() + " is not a " + type + " task");
        }
    }

    private static void requireSafeError(String error) {
        Objects.requireNonNull(error, "safeError");
        if (error.isBlank() || error.length() > MAX_LAST_ERROR_LENGTH || error.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("safeError must be 1 to 1000 characters of text without control characters");
        }
    }

    private static OffsetDateTime at(Instant instant) {
        return Objects.requireNonNull(instant, "now").truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
