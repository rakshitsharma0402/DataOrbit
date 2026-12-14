package io.github.rakshitsharma0402.dataorbit.execution.infrastructure;

import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.NewSchedule;
import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleState;
import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleView;
import io.github.rakshitsharma0402.dataorbit.execution.application.ScheduleRepository;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** {@link ScheduleRepository} on {@code execution_schedules}. */
public final class JdbcScheduleRepository implements ScheduleRepository {

    private static final String COLUMNS = """
            schedule_id, workspace_id, kind, subject_id, position, cron_expression, time_zone, run_at,
            parameters::text AS parameters, state, next_fire_at, last_fired_at, last_outcome, last_job_id,
            last_failure_code, created_at""";

    private final JdbcClient jdbc;

    public JdbcScheduleRepository(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public int replaceAll(WorkspaceId workspaceId, JobKind kind, UUID subjectId, Instant now) {
        return jdbc.sql("""
                UPDATE execution_schedules SET state = 'REPLACED', next_fire_at = NULL, updated_at = :now
                WHERE workspace_id = :workspace AND kind = :kind AND subject_id = :subject AND state <> 'REPLACED'
                """)
                .param("now", Timestamp.from(now))
                .param("workspace", workspaceId.value())
                .param("kind", kind.name())
                .param("subject", subjectId)
                .update();
    }

    @Override
    public void insert(UUID scheduleId, WorkspaceId workspaceId, JobKind kind, UUID subjectId, NewSchedule schedule,
            ScheduleState state, Instant nextFireAt, AccountId createdBy, Instant now) {
        jdbc.sql("""
                INSERT INTO execution_schedules (schedule_id, workspace_id, kind, subject_id, position, schedule_type,
                        run_at, cron_expression, time_zone, parameters, state, next_fire_at, created_by, created_at,
                        updated_at)
                VALUES (:id, :workspace, :kind, :subject, :position, :type, :runAt, :cron, :zone,
                        CAST(:parameters AS JSONB), :state, :next, :createdBy, :now, :now)
                """)
                .param("id", scheduleId)
                .param("workspace", workspaceId.value())
                .param("kind", kind.name())
                .param("subject", subjectId)
                .param("position", schedule.position())
                .param("type", schedule.cron() == null ? "ONCE" : "CRON")
                .param("runAt", schedule.runAt() == null ? null : Timestamp.from(schedule.runAt()))
                .param("cron", schedule.cron())
                .param("zone", schedule.timeZone())
                .param("parameters", schedule.parametersJson())
                .param("state", state.name())
                .param("next", nextFireAt == null ? null : Timestamp.from(nextFireAt))
                .param("createdBy", createdBy == null ? null : createdBy.value())
                .param("now", Timestamp.from(now))
                .update();
    }

    @Override
    public List<ScheduleView> current(WorkspaceId workspaceId, JobKind kind, UUID subjectId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM execution_schedules
                WHERE workspace_id = :workspace AND kind = :kind AND subject_id = :subject AND state <> 'REPLACED'
                ORDER BY position
                """)
                .param("workspace", workspaceId.value())
                .param("kind", kind.name())
                .param("subject", subjectId)
                .query(JdbcScheduleRepository::view)
                .list();
    }

    @Override
    public List<ScheduleView> due(Instant now, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM execution_schedules
                WHERE state = 'ACTIVE' AND next_fire_at <= :now
                ORDER BY next_fire_at, schedule_id
                LIMIT :limit
                """)
                .param("now", Timestamp.from(now))
                .param("limit", limit)
                .query(JdbcScheduleRepository::view)
                .list();
    }

    @Override
    public int advance(UUID scheduleId, Instant slot, Instant next, Instant firedAt, String outcome, UUID jobId,
            String failureCode) {
        return jdbc.sql("""
                UPDATE execution_schedules
                SET next_fire_at = :next,
                    state = CASE WHEN CAST(:next AS TIMESTAMPTZ) IS NULL THEN 'FINISHED' ELSE 'ACTIVE' END,
                    last_fired_at = :firedAt, last_outcome = :outcome, last_job_id = :job,
                    last_failure_code = :failure, updated_at = :firedAt
                WHERE schedule_id = :id AND state = 'ACTIVE' AND next_fire_at = :slot
                """)
                .param("next", next == null ? null : Timestamp.from(next), java.sql.Types.TIMESTAMP)
                .param("firedAt", Timestamp.from(firedAt))
                .param("outcome", outcome)
                .param("job", jobId)
                .param("failure", failureCode)
                .param("id", scheduleId)
                .param("slot", Timestamp.from(slot))
                .update();
    }

    private static ScheduleView view(ResultSet rs, int row) throws SQLException {
        return new ScheduleView(rs.getObject("schedule_id", UUID.class),
                new WorkspaceId(rs.getObject("workspace_id", UUID.class)), JobKind.valueOf(rs.getString("kind")),
                rs.getObject("subject_id", UUID.class), rs.getInt("position"), rs.getString("cron_expression"),
                rs.getString("time_zone"), instant(rs, "run_at"), rs.getString("parameters"),
                ScheduleState.valueOf(rs.getString("state")), instant(rs, "next_fire_at"),
                instant(rs, "last_fired_at"), rs.getString("last_outcome"), rs.getObject("last_job_id", UUID.class),
                rs.getString("last_failure_code"), instant(rs, "created_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
