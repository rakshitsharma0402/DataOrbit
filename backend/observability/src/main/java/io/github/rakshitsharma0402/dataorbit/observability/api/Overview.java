package io.github.rakshitsharma0402.dataorbit.observability.api;

import java.time.Instant;
import java.util.List;

/**
 * A workspace's overview (book 5.16): totals over all time and counts over the last {@code days}
 * days, from the overview projection, and the application's health.
 *
 * @param asOf              when it was read
 * @param days              the window of the counts, in UTC days including today
 * @param assets            active assets
 * @param availableVersions versions not deleted
 * @param storageBytes      bytes of the workspace's versions that are not yet purged
 * @param ingestion         ingestion results in the window
 * @param jobs              job outcomes per kind in the window, by kind name
 * @param quality           quality report outcomes in the window
 * @param health            the application's health status ({@code UP}, {@code DOWN}, ...)
 */
public record Overview(Instant asOf, int days, long assets, long availableVersions, long storageBytes,
        IngestionCounts ingestion, List<JobCounts> jobs, QualityCounts quality, String health) {

    public Overview {
        jobs = List.copyOf(jobs);
    }

    /** Completed, quarantined and failed ingestions. */
    public record IngestionCounts(long completed, long quarantined, long failed) {
    }

    /** Outcomes of one kind of job. */
    public record JobCounts(String kind, long succeeded, long failed, long recoveryRequired, long cancelled) {
    }

    /** Quality reports by outcome. */
    public record QualityCounts(long passed, long failed, long error) {
    }
}
