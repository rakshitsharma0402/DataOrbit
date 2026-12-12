package io.github.rakshitsharma0402.dataorbit.catalog.api;

import java.time.Duration;
import java.util.Objects;

/**
 * Catalog settings ({@code dataorbit.catalog.*}).
 *
 * @param deletionRetention how long a deleted version keeps its bytes before they are purged: at
 *                          least one hour, at most 365 days; 7 days by default (book 5.12)
 */
public record CatalogSettings(Duration deletionRetention) {

    public static final Duration DEFAULT_RETENTION = Duration.ofDays(7);

    public CatalogSettings {
        Objects.requireNonNull(deletionRetention, "deletionRetention");
        if (deletionRetention.compareTo(Duration.ofHours(1)) < 0 || deletionRetention.compareTo(Duration.ofDays(365)) > 0) {
            throw new IllegalArgumentException("deletionRetention must be between 1 hour and 365 days");
        }
    }
}
