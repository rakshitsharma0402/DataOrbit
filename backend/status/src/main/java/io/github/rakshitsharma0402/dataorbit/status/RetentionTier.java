package io.github.rakshitsharma0402.dataorbit.status;

/**
 * The storage tier a valid dataset is retained in, as persisted (handbook chapter 09). It carries
 * the same three values as the Storage API's {@code StorageTier}, which this foundational module
 * cannot depend on (handbook chapter 05).
 */
public enum RetentionTier {
    HOT,
    WARM,
    COLD
}
