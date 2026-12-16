package io.github.rakshitsharma0402.dataorbit.configuration;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One immutable classification-policy revision, as recorded in {@code storage_classification_policies}
 * (handbook chapters 13 and 14). A classified dataset's provenance points at the revision that was
 * actually used; a changed threshold is a new revision, never an update.
 *
 * @param policyId the revision's identity, recorded in job provenance
 * @param revision the revision number, from 1, never reused
 * @param hotMaxBytes the inclusive HOT maximum in decimal bytes, at least 0
 * @param warmMaxBytes the inclusive WARM maximum in decimal bytes, greater than {@code hotMaxBytes}
 * @param createdAt when the revision was first recorded
 */
public record PolicyRevision(UUID policyId, int revision, long hotMaxBytes, long warmMaxBytes, Instant createdAt) {

    public PolicyRevision {
        Objects.requireNonNull(policyId, "policyId");
        Objects.requireNonNull(createdAt, "createdAt");
        if (revision < 1) {
            throw new IllegalArgumentException("revision must be at least 1");
        }
        if (hotMaxBytes < 0 || warmMaxBytes <= hotMaxBytes) {
            throw new IllegalArgumentException("thresholds must satisfy 0 <= hotMaxBytes < warmMaxBytes");
        }
    }

    /** Whether this revision has exactly these thresholds. */
    public boolean hasThresholds(long hot, long warm) {
        return hotMaxBytes == hot && warmMaxBytes == warm;
    }
}
