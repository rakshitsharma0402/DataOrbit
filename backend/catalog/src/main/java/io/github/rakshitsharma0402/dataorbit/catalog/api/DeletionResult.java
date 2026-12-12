package io.github.rakshitsharma0402.dataorbit.catalog.api;

import java.time.Instant;
import java.util.Objects;

/**
 * The outcome of a deletion request: what was marked deleted and when its bytes may be removed.
 *
 * @param deletedVersions how many versions this request marked deleted
 * @param purgeAfter      when their bytes may be removed (now plus the retention window)
 */
public record DeletionResult(int deletedVersions, Instant purgeAfter) {

    public DeletionResult {
        Objects.requireNonNull(purgeAfter, "purgeAfter");
    }
}
