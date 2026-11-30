package io.github.rakshitsharma0402.dataorbit.storage.api;

/**
 * The retention tier a valid dataset is stored in (handbook chapters 09 and 10).
 *
 * <p>This enum is only the vocabulary. The byte boundaries that choose a tier (inclusive, in exact
 * decimal bytes) belong to the injected classification policy, not to Storage: Storage places an
 * object in the tier it is given and never compares sizes itself.
 */
public enum StorageTier {
    HOT,
    WARM,
    COLD
}
