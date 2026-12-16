package io.github.rakshitsharma0402.dataorbit.execution.api;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * Settings of the embedded executor (specification 04, section 5.2).
 *
 * @param maxAttempts  attempts per kind: {@code INGESTION} 3, {@code PIPELINE_RUN} 1, {@code EXPORT} 3,
 *                     {@code SCHEMA_BACKFILL} 3 by default
 * @param timeouts     the deadline of one attempt per kind
 * @param concurrency  how many attempts run at the same time
 * @param pollInterval how often the executor looks for queued and due jobs when nothing woke it
 */
public record JobSettings(Map<JobKind, Integer> maxAttempts, Map<JobKind, Duration> timeouts, int concurrency,
        Duration pollInterval) {

    public JobSettings {
        maxAttempts = Map.copyOf(Objects.requireNonNull(maxAttempts, "maxAttempts"));
        timeouts = Map.copyOf(Objects.requireNonNull(timeouts, "timeouts"));
        Objects.requireNonNull(pollInterval, "pollInterval");
        for (JobKind kind : JobKind.values()) {
            Integer attempts = maxAttempts.get(kind);
            Duration timeout = timeouts.get(kind);
            if (attempts == null || attempts < 1 || attempts > 10) {
                throw new IllegalArgumentException("max attempts of " + kind + " must be between 1 and 10");
            }
            if (timeout == null || timeout.toSeconds() < 1 || timeout.compareTo(Duration.ofDays(1)) > 0) {
                throw new IllegalArgumentException("timeout of " + kind + " must be between 1 second and 1 day");
            }
        }
        if (concurrency < 1 || concurrency > 64) {
            throw new IllegalArgumentException("concurrency must be between 1 and 64");
        }
        if (pollInterval.isNegative() || pollInterval.isZero()) {
            throw new IllegalArgumentException("pollInterval must be positive");
        }
    }

    /** The defaults of specification 04: 3, 1, 3 and 3 attempts, one hour per attempt (a day for the backfill), two at a time. */
    public static JobSettings defaults() {
        Map<JobKind, Integer> attempts = new EnumMap<>(JobKind.class);
        attempts.put(JobKind.INGESTION, 3);
        attempts.put(JobKind.PIPELINE_RUN, 1);
        attempts.put(JobKind.EXPORT, 3);
        attempts.put(JobKind.SCHEMA_BACKFILL, 3);
        Map<JobKind, Duration> timeouts = new EnumMap<>(JobKind.class);
        for (JobKind kind : JobKind.values()) {
            timeouts.put(kind, Duration.ofHours(1));
        }
        // The backfill reads every migrated version in one attempt.
        timeouts.put(JobKind.SCHEMA_BACKFILL, Duration.ofDays(1));
        return new JobSettings(attempts, timeouts, 2, Duration.ofMillis(500));
    }

    /** These settings with another timeout for one kind. */
    public JobSettings withTimeout(JobKind kind, Duration timeout) {
        Map<JobKind, Duration> changed = new EnumMap<>(timeouts);
        changed.put(kind, timeout);
        return new JobSettings(maxAttempts, changed, concurrency, pollInterval);
    }

    /** These settings with another number of attempts for one kind. */
    public JobSettings withMaxAttempts(JobKind kind, int attempts) {
        Map<JobKind, Integer> changed = new EnumMap<>(maxAttempts);
        changed.put(kind, attempts);
        return new JobSettings(changed, timeouts, concurrency, pollInterval);
    }
}
