package io.github.rakshitsharma0402.dataorbit.delivery.api;

/**
 * Where an export delivers (book 5.15). v2 delivers files that are downloaded from DataOrbit;
 * databases, APIs, object storage and external platforms are future destination adapters.
 */
public enum ExportDestination {
    /** A verified file copy, downloaded with its size and SHA-256. */
    FILE
}
