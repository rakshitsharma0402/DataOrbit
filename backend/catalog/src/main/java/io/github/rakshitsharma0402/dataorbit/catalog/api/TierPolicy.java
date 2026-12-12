package io.github.rakshitsharma0402.dataorbit.catalog.api;

/**
 * Chooses the storage tier of a new version by its exact size in bytes. Implemented by the
 * application assembly with the effective classification policy revision, so the catalog never reads
 * configuration (specification 01, dependency inversion).
 */
@FunctionalInterface
public interface TierPolicy {

    TierChoice choose(long sizeBytes);
}
