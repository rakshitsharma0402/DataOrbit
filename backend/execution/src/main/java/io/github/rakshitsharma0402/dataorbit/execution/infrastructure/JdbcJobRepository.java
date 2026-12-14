package io.github.rakshitsharma0402.dataorbit.execution.infrastructure;

import io.github.rakshitsharma0402.dataorbit.execution.api.AttemptState;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobAttemptView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobEventView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobState;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobView;
import io.github.rakshitsharma0402.dataorbit.execution.api.NewJob;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobRepository;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** {@link JobRepository} with plain SQL (ADR-0001). Every transition is a conditional update. */
public final class JdbcJobRepository implements JobRepository {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ACTIVE = "('QUEUED', 'RUNNING', 'RETRY_PENDING', 'RECOVERY_REQUIRED')";
    private static final String COLUMNS = """
            job_id, workspace_id, kind, subject_id, state, step, parameters::text AS parameters, attempt_count,
            max_attempts, timeout_seconds, next_attempt_at, cancel_requested, failure_code, safe_diagnostic,
            created_by, created_at, updated_at, finished_at""";
    /** The fence of a live attempt: this attempt, owned by this run, still running. */
    private static final String LIVE_ATTEMPT = """
             AND attempt_count = :attempt AND EXISTS (SELECT 1 FROM execution_job_attempts a
                 WHERE a.job_id = execution_jobs.job_id AND a.attempt = :attempt AND a.owner_run_id = :run
                 AND a.state = 'RUNNING')""";

    private final JdbcClient jdbc;

    public JdbcJobRepository(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public boolean insert(JobId jobId, NewJob job, int maxAttempts, int timeoutSeconds, AccountId createdBy,
            Instant now) {
        return jdbc.sql("""
                INSERT INTO execution_jobs (job_id, workspace_id, kind, subject_id, state, parameters, max_attempts,
                        timeout_seconds, created_by, created_at, updated_at, schedule_id)
                VALUES (:id, :workspace, :kind, :subject, 'QUEUED', CAST(:parameters AS JSONB), :max, :timeout,
                        :createdBy, :now, :now, :schedule)
                ON CONFLICT DO NOTHING
                """)
                .param("id", jobId.value())
                .param("workspace", job.workspaceId().value())
                .param("kind", job.kind().name())
                .param("subject", job.subjectId())
                .param("parameters", JSON.writeValueAsString(job.parameters()))
                .param("max", maxAttempts)
                .param("timeout", timeoutSeconds)
                .param("createdBy", createdBy == null ? null : createdBy.value())
                .param("now", Timestamp.from(now))
                .param("schedule", job.scheduleId())
                .update() == 1;
    }

    @Override
    public Optional<JobView> find(WorkspaceId workspaceId, JobId jobId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM execution_jobs WHERE job_id = :id AND workspace_id = :workspace")
                .param("id", jobId.value())
                .param("workspace", workspaceId.value())
                .query(JdbcJobRepository::job)
                .optional();
    }

    @Override
    public Optional<JobView> find(JobId jobId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM execution_jobs WHERE job_id = :id")
                .param("id", jobId.value())
                .query(JdbcJobRepository::job)
                .optional();
    }

    @Override
    public Page<JobView> list(WorkspaceId workspaceId, JobState state, PageRequest page) {
        String filter = " WHERE workspace_id = :workspace" + (state == null ? "" : " AND state = :state");
        var items = jdbc.sql("SELECT " + COLUMNS + " FROM execution_jobs" + filter
                        + " ORDER BY created_at DESC, job_id LIMIT :limit OFFSET :offset")
                .param("workspace", workspaceId.value())
                .param("state", state == null ? null : state.name())
                .param("limit", page.size())
                .param("offset", page.offset())
                .query(JdbcJobRepository::job)
                .list();
        long total = jdbc.sql("SELECT count(*) FROM execution_jobs" + filter)
                .param("workspace", workspaceId.value())
                .param("state", state == null ? null : state.name())
                .query(Long.class)
                .single();
        return Page.of(items, page, total);
    }

    @Override
    public Page<JobView> listFor(WorkspaceId workspaceId, JobKind kind, UUID subjectId, JobState state,
            Instant createdFrom, Instant createdTo, PageRequest page) {
        String filter = " WHERE workspace_id = :workspace AND kind = :kind AND subject_id = :subject"
                + (state == null ? "" : " AND state = :state")
                + (createdFrom == null ? "" : " AND created_at >= :createdFrom")
                + (createdTo == null ? "" : " AND created_at < :createdTo");
        var items = jdbc.sql("SELECT " + COLUMNS + " FROM execution_jobs" + filter
                        + " ORDER BY created_at DESC, job_id LIMIT :limit OFFSET :offset")
                .param("workspace", workspaceId.value())
                .param("kind", kind.name())
                .param("subject", subjectId)
                .param("state", state == null ? null : state.name())
                .param("createdFrom", createdFrom == null ? null : Timestamp.from(createdFrom))
                .param("createdTo", createdTo == null ? null : Timestamp.from(createdTo))
                .param("limit", page.size())
                .param("offset", page.offset())
                .query(JdbcJobRepository::job)
                .list();
        long total = jdbc.sql("SELECT count(*) FROM execution_jobs" + filter)
                .param("workspace", workspaceId.value())
                .param("kind", kind.name())
                .param("subject", subjectId)
                .param("state", state == null ? null : state.name())
                .param("createdFrom", createdFrom == null ? null : Timestamp.from(createdFrom))
                .param("createdTo", createdTo == null ? null : Timestamp.from(createdTo))
                .query(Long.class)
                .single();
        return Page.of(items, page, total);
    }

    @Override
    public Optional<JobView> latestFor(WorkspaceId workspaceId, JobKind kind, UUID subjectId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM execution_jobs WHERE workspace_id = :workspace AND kind = :kind"
                        + " AND subject_id = :subject ORDER BY created_at DESC, job_id LIMIT 1")
                .param("workspace", workspaceId.value())
                .param("kind", kind.name())
                .param("subject", subjectId)
                .query(JdbcJobRepository::job)
                .optional();
    }

    @Override
    public List<JobAttemptView> attempts(JobId jobId) {
        return jdbc.sql("SELECT * FROM execution_job_attempts WHERE job_id = :id ORDER BY attempt")
                .param("id", jobId.value())
                .query(JdbcJobRepository::attempt)
                .list();
    }

    @Override
    public Optional<JobAttemptView> attempt(JobId jobId, int attempt) {
        return jdbc.sql("SELECT * FROM execution_job_attempts WHERE job_id = :id AND attempt = :attempt")
                .param("id", jobId.value())
                .param("attempt", attempt)
                .query(JdbcJobRepository::attempt)
                .optional();
    }

    @Override
    public List<JobEventView> events(JobId jobId, long afterSequence, int limit) {
        return jdbc.sql("""
                SELECT event_sequence, event_type, occurred_at, payload::text AS payload FROM execution_job_events
                WHERE job_id = :id AND event_sequence > :after ORDER BY event_sequence LIMIT :limit
                """)
                .param("id", jobId.value())
                .param("after", afterSequence)
                .param("limit", limit)
                .query((rs, row) -> new JobEventView(rs.getLong("event_sequence"), rs.getString("event_type"),
                        rs.getTimestamp("occurred_at").toInstant(), map(rs.getString("payload"))))
                .list();
    }

    @Override
    public void appendEvent(JobId jobId, WorkspaceId workspaceId, String type, Map<String, Object> payload,
            Instant now) {
        jdbc.sql("""
                INSERT INTO execution_job_events (event_id, job_id, workspace_id, event_type, occurred_at, payload)
                VALUES (:id, :job, :workspace, :type, :now, CAST(:payload AS JSONB))
                """)
                .param("id", UUID.randomUUID())
                .param("job", jobId.value())
                .param("workspace", workspaceId.value())
                .param("type", type)
                .param("now", Timestamp.from(now))
                .param("payload", JSON.writeValueAsString(payload))
                .update();
    }

    @Override
    public Optional<Claimed> claimNext(ApplicationRunId run, Instant now) {
        Optional<JobView> claimed = jdbc.sql("""
                UPDATE execution_jobs SET state = 'RUNNING', attempt_count = attempt_count + 1, step = NULL,
                       progress_percent = NULL, failure_code = NULL, safe_diagnostic = NULL, updated_at = :now
                WHERE job_id = (SELECT job_id FROM execution_jobs
                                WHERE state = 'QUEUED' AND NOT cancel_requested AND attempt_count < max_attempts
                                ORDER BY created_at, job_id LIMIT 1 FOR UPDATE SKIP LOCKED)
                  AND state = 'QUEUED'
                RETURNING """ + " " + COLUMNS)
                .param("now", Timestamp.from(now))
                .query(JdbcJobRepository::job)
                .optional();
        if (claimed.isEmpty()) {
            return Optional.empty();
        }
        JobView job = claimed.get();
        Instant deadline = now.plusSeconds(job.timeoutSeconds());
        jdbc.sql("""
                INSERT INTO execution_job_attempts (job_id, attempt, owner_run_id, state, started_at, deadline_at)
                VALUES (:job, :attempt, :run, 'RUNNING', :now, :deadline)
                """)
                .param("job", job.jobId().value())
                .param("attempt", job.attemptCount())
                .param("run", run.value())
                .param("now", Timestamp.from(now))
                .param("deadline", Timestamp.from(deadline))
                .update();
        return Optional.of(new Claimed(job, job.attemptCount(), deadline));
    }

    @Override
    public List<JobId> dueRetries(Instant now, int limit) {
        return jdbc.sql("""
                SELECT job_id FROM execution_jobs WHERE state = 'RETRY_PENDING' AND next_attempt_at <= :now
                ORDER BY next_attempt_at, job_id LIMIT :limit
                """)
                .param("now", Timestamp.from(now))
                .param("limit", limit)
                .query((rs, row) -> new JobId(rs.getObject(1, UUID.class)))
                .list();
    }

    @Override
    public boolean requeue(JobId jobId, Instant now) {
        return jdbc.sql("""
                UPDATE execution_jobs SET state = 'QUEUED', next_attempt_at = NULL, updated_at = :now
                WHERE job_id = :id AND state = 'RETRY_PENDING' AND next_attempt_at <= :now AND NOT cancel_requested
                """)
                .param("id", jobId.value())
                .param("now", Timestamp.from(now))
                .update() == 1;
    }

    @Override
    public boolean step(JobId jobId, int attempt, ApplicationRunId run, String step, Instant now) {
        return jdbc.sql("UPDATE execution_jobs SET step = :step, updated_at = :now"
                        + " WHERE job_id = :id AND state = 'RUNNING'" + LIVE_ATTEMPT)
                .param("step", step)
                .param("now", Timestamp.from(now))
                .param("id", jobId.value())
                .param("attempt", attempt)
                .param("run", run.value())
                .update() == 1;
    }

    @Override
    public boolean finishRunning(JobId jobId, int attempt, ApplicationRunId run, boolean requireNoCancel,
            Ending ending, Instant now) {
        boolean changed = updateJob(ending, now, "WHERE job_id = :id AND state = 'RUNNING'" + LIVE_ATTEMPT
                + (requireNoCancel ? " AND NOT cancel_requested" : ""), jobId, attempt, run);
        if (!changed) {
            return false;
        }
        int attempts = jdbc.sql("""
                UPDATE execution_job_attempts SET state = :state, finished_at = :now, failure_code = :code,
                       retryable = :retryable
                WHERE job_id = :id AND attempt = :attempt AND owner_run_id = :run AND state = 'RUNNING'
                """)
                .param("state", ending.attemptState().name())
                .param("now", Timestamp.from(now))
                .param("code", ending.failureCode())
                .param("retryable", ending.retryable())
                .param("id", jobId.value())
                .param("attempt", attempt)
                .param("run", run.value())
                .update();
        if (attempts != 1) {
            throw new IllegalStateException("the attempt changed while its job was being finished");
        }
        return true;
    }

    private boolean updateJob(Ending ending, Instant now, String where, JobId jobId, int attempt,
            ApplicationRunId run) {
        boolean terminal = ending.jobState().terminal();
        return jdbc.sql("""
                UPDATE execution_jobs SET state = :state, failure_code = :code, safe_diagnostic = :diagnostic,
                       next_attempt_at = :next, progress_percent = NULL, updated_at = :now,
                       finished_at = CASE WHEN :terminal THEN CAST(:now AS TIMESTAMPTZ) END
                """ + where)
                .param("state", ending.jobState().name())
                .param("code", ending.failureCode())
                .param("diagnostic", ending.safeDiagnostic())
                .param("next", ending.nextAttemptAt() == null ? null : Timestamp.from(ending.nextAttemptAt()))
                .param("now", Timestamp.from(now))
                .param("terminal", terminal)
                .param("id", jobId.value())
                .param("attempt", attempt)
                .param("run", run == null ? null : run.value())
                .update() == 1;
    }

    @Override
    public boolean requestCancel(WorkspaceId workspaceId, JobId jobId, Instant now) {
        return jdbc.sql("""
                UPDATE execution_jobs SET cancel_requested = TRUE, updated_at = :now
                WHERE job_id = :id AND workspace_id = :workspace AND state = 'RUNNING'
                """)
                .param("now", Timestamp.from(now))
                .param("id", jobId.value())
                .param("workspace", workspaceId.value())
                .update() == 1;
    }

    @Override
    public boolean cancelWaiting(WorkspaceId workspaceId, JobId jobId, JobState from, Instant now) {
        if (from != JobState.QUEUED && from != JobState.RETRY_PENDING) {
            throw new IllegalArgumentException("only QUEUED and RETRY_PENDING jobs are cancelled at once");
        }
        return jdbc.sql("""
                UPDATE execution_jobs SET state = 'CANCELLED', next_attempt_at = NULL, finished_at = :now,
                       updated_at = :now
                WHERE job_id = :id AND workspace_id = :workspace AND state = :from
                """)
                .param("now", Timestamp.from(now))
                .param("id", jobId.value())
                .param("workspace", workspaceId.value())
                .param("from", from.name())
                .update() == 1;
    }

    @Override
    public boolean reviewRetry(WorkspaceId workspaceId, JobId jobId, Instant now) {
        return jdbc.sql("""
                UPDATE execution_jobs SET state = 'QUEUED', max_attempts = max_attempts + 1, failure_code = NULL,
                       safe_diagnostic = NULL, cancel_requested = FALSE, updated_at = :now
                WHERE job_id = :id AND workspace_id = :workspace AND state = 'RECOVERY_REQUIRED'
                  AND NOT EXISTS (SELECT 1 FROM execution_job_attempts a
                                  WHERE a.job_id = execution_jobs.job_id AND a.state = 'RUNNING')
                """)
                .param("now", Timestamp.from(now))
                .param("id", jobId.value())
                .param("workspace", workspaceId.value())
                .update() == 1;
    }

    @Override
    public boolean reviewClose(WorkspaceId workspaceId, JobId jobId, Instant now) {
        return jdbc.sql("""
                UPDATE execution_jobs SET state = 'FAILED', failure_code = COALESCE(failure_code, 'JOB_REVIEW_CLOSED'),
                       finished_at = :now, updated_at = :now
                WHERE job_id = :id AND workspace_id = :workspace AND state = 'RECOVERY_REQUIRED'
                """)
                .param("now", Timestamp.from(now))
                .param("id", jobId.value())
                .param("workspace", workspaceId.value())
                .update() == 1;
    }

    @Override
    public List<Orphan> orphans(ApplicationRunId currentRun) {
        return jdbc.sql("""
                SELECT j.job_id, a.attempt, a.owner_run_id, a.state FROM execution_jobs j
                JOIN execution_job_attempts a ON a.job_id = j.job_id AND a.attempt = j.attempt_count
                WHERE j.state = 'RUNNING'
                  AND ((a.state = 'RUNNING' AND a.owner_run_id <> :run) OR a.state = 'INTERRUPTED')
                ORDER BY j.created_at, j.job_id
                """)
                .param("run", currentRun.value())
                .query((rs, row) -> new Orphan(new JobId(rs.getObject("job_id", UUID.class)), rs.getInt("attempt"),
                        rs.getObject("owner_run_id", UUID.class), AttemptState.valueOf(rs.getString("state"))))
                .list();
    }

    @Override
    public boolean interrupt(JobId jobId, int attempt, UUID staleOwner, Instant now) {
        return jdbc.sql("""
                UPDATE execution_job_attempts SET state = 'INTERRUPTED', finished_at = :now
                WHERE job_id = :id AND attempt = :attempt AND owner_run_id = :owner AND state = 'RUNNING'
                """)
                .param("now", Timestamp.from(now))
                .param("id", jobId.value())
                .param("attempt", attempt)
                .param("owner", staleOwner)
                .update() == 1;
    }

    @Override
    public boolean finishInterrupted(JobId jobId, int attempt, Ending ending, Instant now) {
        boolean changed = updateJob(ending, now, """
                WHERE job_id = :id AND state = 'RUNNING' AND attempt_count = :attempt
                  AND EXISTS (SELECT 1 FROM execution_job_attempts a WHERE a.job_id = execution_jobs.job_id
                              AND a.attempt = :attempt AND a.state = 'INTERRUPTED')
                """, jobId, attempt, null);
        if (changed && ending.failureCode() != null) {
            jdbc.sql("UPDATE execution_job_attempts SET failure_code = :code, retryable = :retryable"
                            + " WHERE job_id = :id AND attempt = :attempt AND state = 'INTERRUPTED'")
                    .param("code", ending.failureCode())
                    .param("retryable", ending.retryable())
                    .param("id", jobId.value())
                    .param("attempt", attempt)
                    .update();
        }
        return changed;
    }

    // --- Rows ----------------------------------------------------------------------------------

    private static JobView job(ResultSet rs, int row) throws SQLException {
        UUID createdBy = rs.getObject("created_by", UUID.class);
        Timestamp next = rs.getTimestamp("next_attempt_at");
        Timestamp finished = rs.getTimestamp("finished_at");
        Map<String, Object> parameters = map(rs.getString("parameters"));
        Map<String, String> strings = new java.util.LinkedHashMap<>();
        parameters.forEach((key, value) -> strings.put(key, String.valueOf(value)));
        return new JobView(
                new JobId(rs.getObject("job_id", UUID.class)),
                new WorkspaceId(rs.getObject("workspace_id", UUID.class)),
                JobKind.valueOf(rs.getString("kind")),
                rs.getObject("subject_id", UUID.class),
                JobState.valueOf(rs.getString("state")),
                rs.getString("step"),
                strings,
                rs.getInt("attempt_count"),
                rs.getInt("max_attempts"),
                rs.getInt("timeout_seconds"),
                next == null ? null : next.toInstant(),
                rs.getBoolean("cancel_requested"),
                rs.getString("failure_code"),
                rs.getString("safe_diagnostic"),
                createdBy == null ? null : new AccountId(createdBy),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(),
                finished == null ? null : finished.toInstant());
    }

    private static JobAttemptView attempt(ResultSet rs, int row) throws SQLException {
        Timestamp finished = rs.getTimestamp("finished_at");
        Object retryable = rs.getObject("retryable");
        return new JobAttemptView(rs.getInt("attempt"), rs.getObject("owner_run_id", UUID.class),
                AttemptState.valueOf(rs.getString("state")), rs.getTimestamp("started_at").toInstant(),
                rs.getTimestamp("deadline_at").toInstant(), finished == null ? null : finished.toInstant(),
                rs.getString("failure_code"), retryable == null ? null : (Boolean) retryable);
    }

    private static Map<String, Object> map(String json) {
        if (json == null) {
            return Map.of();
        }
        return JSON.readValue(json, new TypeReference<Map<String, Object>>() { });
    }
}
