package io.github.rakshitsharma0402.dataorbit.observability.application;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.observability.api.HealthProbe;
import io.github.rakshitsharma0402.dataorbit.observability.api.Overview;
import io.github.rakshitsharma0402.dataorbit.observability.api.OverviewQueries;
import io.github.rakshitsharma0402.dataorbit.observability.domain.CounterChanges;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** The overview from the projection's counters: two aggregate queries, whatever the workspace's size. */
public final class OverviewService implements OverviewQueries {

    private final OverviewRepository repository;
    private final AccessControl access;
    private final HealthProbe health;
    private final Clock clock;

    public OverviewService(OverviewRepository repository, AccessControl access, HealthProbe health, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.access = Objects.requireNonNull(access, "access");
        this.health = Objects.requireNonNull(health, "health");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public Overview overview(WorkspaceContext context, int days) {
        if (days < 1 || days > MAX_DAYS) {
            throw InvalidRequestException.field("days", "OUT_OF_RANGE", "days must be between 1 and " + MAX_DAYS + ".");
        }
        access.require(context, Permission.WORKSPACE_READ);
        Instant now = clock.instant();
        LocalDate since = now.atZone(ZoneOffset.UTC).toLocalDate().minusDays(days - 1L);
        OverviewRepository.Totals totals = repository.totals(context.workspaceId(), since);
        return new Overview(now, days, totals.allTime(CounterChanges.ASSETS), totals.allTime(CounterChanges.VERSIONS),
                totals.allTime(CounterChanges.STORAGE_BYTES),
                new Overview.IngestionCounts(totals.window(CounterChanges.INGESTION_COMPLETED),
                        totals.window(CounterChanges.INGESTION_QUARANTINED),
                        totals.window(CounterChanges.JOBS + ".failed.INGESTION")),
                jobs(totals.window()),
                new Overview.QualityCounts(totals.window(CounterChanges.QUALITY + ".PASSED"),
                        totals.window(CounterChanges.QUALITY + ".FAILED"),
                        totals.window(CounterChanges.QUALITY + ".ERROR")),
                health.status());
    }

    /** Job outcomes per kind, ordered by kind; a kind appears once it has any outcome in the window. */
    private static List<Overview.JobCounts> jobs(Map<String, Long> window) {
        Map<String, long[]> kinds = new TreeMap<>();
        List<String> events = List.of("succeeded", "failed", "recovery-required", "cancelled");
        window.forEach((counter, value) -> {
            for (int i = 0; i < events.size(); i++) {
                String prefix = CounterChanges.JOBS + "." + events.get(i) + ".";
                if (counter.startsWith(prefix)) {
                    kinds.computeIfAbsent(counter.substring(prefix.length()), kind -> new long[4])[i] += value;
                }
            }
        });
        return kinds.entrySet().stream()
                .map(e -> new Overview.JobCounts(e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[2],
                        e.getValue()[3]))
                .toList();
    }
}
