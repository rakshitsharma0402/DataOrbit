package io.github.rakshitsharma0402.dataorbit.observability.application;

import io.github.rakshitsharma0402.dataorbit.kernel.api.EventId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.observability.domain.CounterChanges.Change;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

/** The overview tables, {@code observability_overview_events} and {@code observability_overview_counters}. */
public interface OverviewRepository {

    /**
     * Records one change of an event and adds it to its counter, unless the event's change to that
     * counter is already recorded. Runs inside the caller's transaction.
     */
    void apply(EventId eventId, WorkspaceId workspaceId, LocalDate bucket, Instant occurredAt, Change change);

    /** Empties the counters and sums them again from the recorded changes. */
    void rebuild();

    /** The workspace's counters summed over all days, and over the days from {@code since}. */
    Totals totals(WorkspaceId workspaceId, LocalDate since);

    /** Counter sums: over all time, and within the window. */
    record Totals(Map<String, Long> allTime, Map<String, Long> window) {

        public long allTime(String counter) {
            return allTime.getOrDefault(counter, 0L);
        }

        public long window(String counter) {
            return window.getOrDefault(counter, 0L);
        }
    }
}
