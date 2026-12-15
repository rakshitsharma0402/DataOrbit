package io.github.rakshitsharma0402.dataorbit.observability.domain;

import java.util.List;
import java.util.Map;

/**
 * Which overview counters an event changes (specification 02, section 2.13). Pure: the same event
 * always gives the same changes, so the projection can be rebuilt from its recorded changes.
 */
public final class CounterChanges {

    public static final String ASSETS = "assets";
    public static final String VERSIONS = "versions";
    public static final String STORAGE_BYTES = "storage.bytes";
    public static final String INGESTION_COMPLETED = "ingestion.completed";
    public static final String INGESTION_QUARANTINED = "ingestion.quarantined";
    /** Followed by {@code .<outcome>}: PASSED, FAILED or ERROR. */
    public static final String QUALITY = "quality";
    /** Followed by {@code .<event>.<kind>}, for example {@code jobs.failed.PIPELINE_RUN}. */
    public static final String JOBS = "jobs";

    private static final List<String> JOB_EVENTS = List.of("succeeded", "failed", "recovery-required", "cancelled");

    private CounterChanges() {
    }

    /**
     * One change to a counter.
     *
     * @param counter   the counter
     * @param delta     the amount added; ignored when {@code reverses}
     * @param subjectId the resource the change is about (a version for storage), or {@code null}
     * @param reverses  whether the change takes back what an earlier change recorded for the same
     *                  counter and subject (a purged version's bytes)
     */
    public record Change(String counter, long delta, String subjectId, boolean reverses) {
    }

    /** The changes of an event, or none when the overview does not count it. */
    public static List<Change> of(String type, String subjectId, Map<String, ?> data) {
        return switch (type) {
            case "catalog.asset.registered" -> List.of(new Change(ASSETS, 1, null, false));
            case "catalog.asset.deleted" -> List.of(new Change(ASSETS, -1, null, false));
            case "catalog.asset-version.registered" -> List.of(new Change(VERSIONS, 1, null, false),
                    new Change(STORAGE_BYTES, number(data.get("sizeBytes")), subjectId, false));
            case "catalog.asset-version.deletion-requested" -> List.of(new Change(VERSIONS, -1, null, false));
            case "catalog.asset-version.purged" -> subjectId == null ? List.of()
                    : List.of(new Change(STORAGE_BYTES, 0, subjectId, true));
            case "ingestion.request.completed" -> List.of(new Change(INGESTION_COMPLETED, 1, null, false));
            case "ingestion.request.quarantined" -> List.of(new Change(INGESTION_QUARANTINED, 1, null, false));
            case "quality.report.recorded" -> data.get("outcome") instanceof String outcome
                    ? List.of(new Change(QUALITY + "." + outcome, 1, null, false)) : List.of();
            default -> jobChange(type, data);
        };
    }

    private static List<Change> jobChange(String type, Map<String, ?> data) {
        String prefix = "execution.job.";
        if (!type.startsWith(prefix) || !(data.get("kind") instanceof String kind)) {
            return List.of();
        }
        String event = type.substring(prefix.length());
        return JOB_EVENTS.contains(event) ? List.of(new Change(JOBS + "." + event + "." + kind, 1, null, false)) : List.of();
    }

    private static long number(Object value) {
        return value instanceof Number number ? number.longValue() : 0;
    }
}
