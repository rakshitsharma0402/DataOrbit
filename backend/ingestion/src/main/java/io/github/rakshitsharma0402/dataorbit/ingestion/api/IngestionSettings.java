package io.github.rakshitsharma0402.dataorbit.ingestion.api;

import java.time.Duration;
import java.util.Objects;

/**
 * Settings of v2 ingestion, given by the application assembly.
 *
 * @param maxUploadBytes      the largest upload accepted, counted in actual bytes
 * @param quarantineRetention how long quarantined bytes are kept before they expire
 * @param storageProvider     the provider of the configured storage adapter ({@code local}), used to
 *                            name objects an abandoned attempt may have written
 */
public record IngestionSettings(long maxUploadBytes, Duration quarantineRetention, String storageProvider) {

    public IngestionSettings {
        Objects.requireNonNull(quarantineRetention, "quarantineRetention");
        Objects.requireNonNull(storageProvider, "storageProvider");
        if (maxUploadBytes < 1) {
            throw new IllegalArgumentException("maxUploadBytes must be positive");
        }
        if (quarantineRetention.isNegative() || quarantineRetention.isZero()) {
            throw new IllegalArgumentException("quarantineRetention must be positive");
        }
    }
}
