package io.github.rakshitsharma0402.dataorbit.execution.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;

import io.github.rakshitsharma0402.dataorbit.execution.api.MaintenanceTask;
import io.github.rakshitsharma0402.dataorbit.execution.api.NewTask;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskState;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskType;
import io.github.rakshitsharma0402.dataorbit.execution.application.TaskRepository;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;

/** {@link TaskRepository} on {@code execution_maintenance_tasks} with plain SQL (ADR-0001). */
public final class JdbcTaskRepository implements TaskRepository {

    private static final String COLUMNS = """
            task_id, workspace_id, task_type, subject_id, state, target_provider, target_object_key,
            expected_sha256, due_at, attempt_count, last_error, updated_at""";

    private final JdbcClient jdbc;

    public JdbcTaskRepository(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public boolean insert(UUID taskId, NewTask task, Instant now) {
        return jdbc.sql("""
                INSERT INTO execution_maintenance_tasks (task_id, workspace_id, task_type, subject_id, state,
                        target_provider, target_object_key, expected_sha256, due_at, created_at, updated_at)
                VALUES (:id, :workspace, :type, :subject, 'PENDING', :provider, :key, :sha, :due, :now, :now)
                ON CONFLICT DO NOTHING
                """)
                .param("id", taskId)
                .param("workspace", task.workspaceId().value())
                .param("type", task.type().name())
                .param("subject", task.subjectId())
                .param("provider", task.targetProvider())
                .param("key", task.targetKey())
                .param("sha", task.expectedSha256())
                .param("due", Timestamp.from(task.dueAt()))
                .param("now", Timestamp.from(now))
                .update() == 1;
    }

    @Override
    public Optional<MaintenanceTask> latest(UUID subjectId, TaskType type) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM execution_maintenance_tasks WHERE subject_id = :subject"
                        + " AND task_type = :type ORDER BY created_at DESC, task_id LIMIT 1")
                .param("subject", subjectId)
                .param("type", type.name())
                .query(JdbcTaskRepository::task)
                .optional();
    }

    @Override
    public List<UUID> due(Instant now, int limit) {
        return jdbc.sql("""
                SELECT task_id FROM execution_maintenance_tasks
                WHERE state IN ('PENDING', 'RETRY_PENDING') AND due_at <= :now
                ORDER BY due_at, task_id LIMIT :limit
                """)
                .param("now", Timestamp.from(now))
                .param("limit", limit)
                .query(UUID.class)
                .list();
    }

    @Override
    public Optional<MaintenanceTask> claim(UUID taskId, ApplicationRunId run, Instant now) {
        return jdbc.sql("UPDATE execution_maintenance_tasks SET state = 'RUNNING', owner_run_id = :run,"
                        + " attempt_count = attempt_count + 1, updated_at = :now"
                        + " WHERE task_id = :id AND state IN ('PENDING', 'RETRY_PENDING') AND due_at <= :now"
                        + " RETURNING " + COLUMNS)
                .param("id", taskId)
                .param("run", run.value())
                .param("now", Timestamp.from(now))
                .query(JdbcTaskRepository::task)
                .optional();
    }

    @Override
    public boolean complete(UUID taskId, ApplicationRunId run, Instant now) {
        return jdbc.sql("UPDATE execution_maintenance_tasks SET state = 'COMPLETED', owner_run_id = NULL,"
                        + " last_error = NULL, updated_at = :now"
                        + " WHERE task_id = :id AND state = 'RUNNING' AND owner_run_id = :run")
                .param("id", taskId).param("run", run.value()).param("now", Timestamp.from(now))
                .update() == 1;
    }

    @Override
    public boolean retry(UUID taskId, ApplicationRunId run, String reason, Instant dueAt, Instant now) {
        return jdbc.sql("UPDATE execution_maintenance_tasks SET state = 'RETRY_PENDING', owner_run_id = NULL,"
                        + " last_error = :reason, due_at = :due, updated_at = :now"
                        + " WHERE task_id = :id AND state = 'RUNNING' AND owner_run_id = :run")
                .param("id", taskId).param("run", run.value()).param("reason", reason)
                .param("due", Timestamp.from(dueAt)).param("now", Timestamp.from(now))
                .update() == 1;
    }

    @Override
    public boolean block(UUID taskId, ApplicationRunId run, String reason, Instant now) {
        return jdbc.sql("UPDATE execution_maintenance_tasks SET state = 'BLOCKED', owner_run_id = NULL,"
                        + " last_error = :reason, updated_at = :now"
                        + " WHERE task_id = :id AND state = 'RUNNING' AND owner_run_id = :run")
                .param("id", taskId).param("run", run.value()).param("reason", reason)
                .param("now", Timestamp.from(now))
                .update() == 1;
    }

    @Override
    public int blockAbandoned(ApplicationRunId currentRun, String reason, Instant now) {
        return jdbc.sql("UPDATE execution_maintenance_tasks SET state = 'BLOCKED', owner_run_id = NULL,"
                        + " last_error = :reason, updated_at = :now"
                        + " WHERE state = 'RUNNING' AND owner_run_id <> :run")
                .param("run", currentRun.value()).param("reason", reason).param("now", Timestamp.from(now))
                .update();
    }

    @Override
    public Optional<MaintenanceTask> find(WorkspaceId workspaceId, UUID taskId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM execution_maintenance_tasks"
                        + " WHERE workspace_id = :workspace AND task_id = :id")
                .param("workspace", workspaceId.value())
                .param("id", taskId)
                .query(JdbcTaskRepository::task)
                .optional();
    }

    @Override
    public Page<MaintenanceTask> list(WorkspaceId workspaceId, TaskState state, PageRequest page) {
        String filter = " WHERE workspace_id = :workspace" + (state == null ? "" : " AND state = :state");
        var items = jdbc.sql("SELECT " + COLUMNS + " FROM execution_maintenance_tasks" + filter
                        + " ORDER BY updated_at DESC, task_id LIMIT :limit OFFSET :offset")
                .param("workspace", workspaceId.value())
                .param("state", state == null ? null : state.name())
                .param("limit", page.size())
                .param("offset", page.offset())
                .query(JdbcTaskRepository::task)
                .list();
        long total = jdbc.sql("SELECT count(*) FROM execution_maintenance_tasks" + filter)
                .param("workspace", workspaceId.value())
                .param("state", state == null ? null : state.name())
                .query(Long.class)
                .single();
        return Page.of(items, page, total);
    }

    @Override
    public Optional<MaintenanceTask> claimBlocked(WorkspaceId workspaceId, UUID taskId, ApplicationRunId run,
            Instant now) {
        return jdbc.sql("UPDATE execution_maintenance_tasks SET state = 'RUNNING', owner_run_id = :run,"
                        + " attempt_count = attempt_count + 1, updated_at = :now"
                        + " WHERE workspace_id = :workspace AND task_id = :id AND state = 'BLOCKED'"
                        + " RETURNING " + COLUMNS)
                .param("workspace", workspaceId.value())
                .param("id", taskId)
                .param("run", run.value())
                .param("now", Timestamp.from(now))
                .query(JdbcTaskRepository::task)
                .optional();
    }

    @Override
    public boolean close(WorkspaceId workspaceId, UUID taskId, String reason, Instant now) {
        return jdbc.sql("UPDATE execution_maintenance_tasks SET state = 'CLOSED', last_error = :reason,"
                        + " updated_at = :now WHERE workspace_id = :workspace AND task_id = :id AND state = 'BLOCKED'")
                .param("workspace", workspaceId.value())
                .param("id", taskId)
                .param("reason", reason)
                .param("now", Timestamp.from(now))
                .update() == 1;
    }

    private static MaintenanceTask task(ResultSet rs, int row) throws SQLException {
        return new MaintenanceTask(
                rs.getObject("task_id", UUID.class),
                new WorkspaceId(rs.getObject("workspace_id", UUID.class)),
                TaskType.valueOf(rs.getString("task_type")),
                rs.getObject("subject_id", UUID.class),
                TaskState.valueOf(rs.getString("state")),
                rs.getString("target_provider"),
                rs.getString("target_object_key"),
                rs.getString("expected_sha256"),
                rs.getTimestamp("due_at").toInstant(),
                rs.getInt("attempt_count"),
                rs.getString("last_error"),
                rs.getTimestamp("updated_at").toInstant());
    }
}
