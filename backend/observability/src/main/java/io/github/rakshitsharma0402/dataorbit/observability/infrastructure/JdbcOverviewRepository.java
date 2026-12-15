package io.github.rakshitsharma0402.dataorbit.observability.infrastructure;

import io.github.rakshitsharma0402.dataorbit.kernel.api.EventId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.observability.application.OverviewRepository;
import io.github.rakshitsharma0402.dataorbit.observability.domain.CounterChanges.Change;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The overview projection with JdbcClient (ADR-0001). Only {@code observability_} tables. */
public final class JdbcOverviewRepository implements OverviewRepository {

    private final JdbcClient jdbc;

    public JdbcOverviewRepository(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public void apply(EventId eventId, WorkspaceId workspaceId, LocalDate bucket, Instant occurredAt, Change change) {
        // A reversing change takes back the earlier positive change for the same counter and subject;
        // without one (recorded before the projection existed), nothing is recorded.
        String source = change.reverses()
                ? """
                  SELECT -delta FROM observability_overview_events
                  WHERE counter = :counter AND subject_id = :subject AND workspace_id = :workspace AND delta > 0
                  ORDER BY occurred_at LIMIT 1"""
                : "SELECT CAST(:delta AS bigint)";
        List<Long> recorded = jdbc.sql("""
                INSERT INTO observability_overview_events (event_id, counter, workspace_id, subject_id, bucket_date,
                                                           delta, occurred_at)
                SELECT :event, :counter, :workspace, :subject, :bucket, d.delta, :occurred
                FROM (%s) AS d (delta)
                ON CONFLICT (event_id, counter) DO NOTHING
                RETURNING delta
                """.formatted(source))
                .param("event", eventId.value())
                .param("counter", change.counter())
                .param("workspace", workspaceId.value())
                .param("subject", change.subjectId())
                .param("bucket", Date.valueOf(bucket))
                .param("delta", change.delta())
                .param("occurred", Timestamp.from(occurredAt))
                .query(Long.class).list();
        if (recorded.isEmpty()) {
            return;
        }
        jdbc.sql("""
                INSERT INTO observability_overview_counters (workspace_id, counter, bucket_date, value)
                VALUES (:workspace, :counter, :bucket, :delta)
                ON CONFLICT (workspace_id, counter, bucket_date)
                DO UPDATE SET value = observability_overview_counters.value + EXCLUDED.value
                """)
                .param("workspace", workspaceId.value())
                .param("counter", change.counter())
                .param("bucket", Date.valueOf(bucket))
                .param("delta", recorded.getFirst())
                .update();
    }

    @Override
    public void rebuild() {
        // The lock makes a projector that is adding a change wait until the rebuild has committed, so
        // its change is counted exactly once: in the rebuilt sums if it committed first, after them if not.
        jdbc.sql("LOCK TABLE observability_overview_counters IN EXCLUSIVE MODE").update();
        jdbc.sql("DELETE FROM observability_overview_counters").update();
        jdbc.sql("""
                INSERT INTO observability_overview_counters (workspace_id, counter, bucket_date, value)
                SELECT workspace_id, counter, bucket_date, sum(delta)
                FROM observability_overview_events
                GROUP BY workspace_id, counter, bucket_date
                """).update();
    }

    @Override
    public Totals totals(WorkspaceId workspaceId, LocalDate since) {
        Map<String, Long> allTime = new HashMap<>();
        Map<String, Long> window = new HashMap<>();
        jdbc.sql("""
                SELECT counter, sum(value) AS all_time, sum(value) FILTER (WHERE bucket_date >= :since) AS in_window
                FROM observability_overview_counters
                WHERE workspace_id = :workspace
                GROUP BY counter
                """)
                .param("workspace", workspaceId.value())
                .param("since", Date.valueOf(since))
                .query((rs, row) -> {
                    allTime.put(rs.getString("counter"), rs.getLong("all_time"));
                    window.put(rs.getString("counter"), rs.getLong("in_window"));
                    return null;
                }).list();
        return new Totals(allTime, window);
    }
}
