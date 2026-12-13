package io.github.rakshitsharma0402.dataorbit.ingestion.api;

/** What became of staged bytes (V1 disposition; {@code STORED} becomes {@code REGISTERED}). */
public enum Disposition {
    /** No outcome yet. */
    NONE,
    /** The bytes are a registered asset version. */
    REGISTERED,
    /** The bytes failed their format check and are kept in quarantine until expiry. */
    QUARANTINED,
    /** The quarantined bytes were removed after the retention window. */
    EXPIRED
}
