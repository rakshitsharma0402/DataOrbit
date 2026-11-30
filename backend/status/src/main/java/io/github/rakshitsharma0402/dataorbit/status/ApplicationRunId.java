package io.github.rakshitsharma0402.dataorbit.status;

import java.util.Objects;
import java.util.UUID;

/**
 * The identity of one running backend process (ADR-0002).
 *
 * <p>A new random ID is created at every start, only after the process holds exclusive ownership
 * of the database. Every upload attempt, processing job and maintenance claim records it as its
 * owner. Because ownership is exclusive, a claim owned by any other run ID was left by a run that
 * has ended: it is reconciled from evidence, never resumed or reclaimed blindly.
 *
 * @param value the run's UUID
 */
public record ApplicationRunId(UUID value) {

    public ApplicationRunId {
        Objects.requireNonNull(value, "value");
    }

    /** A new, random run ID. */
    public static ApplicationRunId random() {
        return new ApplicationRunId(UUID.randomUUID());
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
