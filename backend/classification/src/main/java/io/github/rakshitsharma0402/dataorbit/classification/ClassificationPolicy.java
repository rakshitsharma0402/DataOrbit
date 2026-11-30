package io.github.rakshitsharma0402.dataorbit.classification;

import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;

/**
 * The immutable size thresholds that choose a storage tier (handbook chapters 09 and 14).
 *
 * <p>Both thresholds are inclusive upper bounds in exact <em>decimal</em> bytes (1 MB = 1,000,000
 * bytes): a size up to {@code hotMaxBytes} is HOT, up to {@code warmMaxBytes} is WARM, and anything
 * larger is COLD. The application builds one policy at startup and injects it; the classifier never
 * reads configuration. There is no upper size limit here: upload eligibility belongs to Ingestion.
 *
 * @param hotMaxBytes the largest HOT size, at least 0
 * @param warmMaxBytes the largest WARM size, greater than {@code hotMaxBytes}
 */
public record ClassificationPolicy(long hotMaxBytes, long warmMaxBytes) {

    /** Handbook default HOT maximum: 10 MB, decimal (10 × 1,000,000 bytes). */
    public static final long DEFAULT_HOT_MAX_BYTES = 10L * 1_000_000;

    /** Handbook default WARM maximum: 100 MB, decimal (100 × 1,000,000 bytes). */
    public static final long DEFAULT_WARM_MAX_BYTES = 100L * 1_000_000;

    /** The handbook default policy. */
    public static final ClassificationPolicy DEFAULTS =
            new ClassificationPolicy(DEFAULT_HOT_MAX_BYTES, DEFAULT_WARM_MAX_BYTES);

    public ClassificationPolicy {
        if (hotMaxBytes < 0) {
            throw new IllegalArgumentException("hotMaxBytes must not be negative, was " + hotMaxBytes);
        }
        if (warmMaxBytes <= hotMaxBytes) {
            throw new IllegalArgumentException(
                    "warmMaxBytes must be greater than hotMaxBytes, was " + warmMaxBytes + " <= " + hotMaxBytes);
        }
    }

    /**
     * The tier for an exact size, by integer comparison with the inclusive thresholds.
     *
     * @throws IllegalArgumentException if {@code sizeBytes} is negative
     */
    public StorageTier tierFor(long sizeBytes) {
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative, was " + sizeBytes);
        }
        if (sizeBytes <= hotMaxBytes) {
            return StorageTier.HOT;
        }
        if (sizeBytes <= warmMaxBytes) {
            return StorageTier.WARM;
        }
        return StorageTier.COLD;
    }
}
