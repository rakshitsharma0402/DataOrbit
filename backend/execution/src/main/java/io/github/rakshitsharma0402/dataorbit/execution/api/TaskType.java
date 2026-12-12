package io.github.rakshitsharma0402.dataorbit.execution.api;

/**
 * The kinds of durable maintenance task (specification 03, section 3.6). Each type has exactly one
 * {@link TaskHandler}, registered by the domain that owns the work.
 */
public enum TaskType {
    /** Removes a staged upload after its retained copy is committed (ingestion, M3). */
    STAGING_CLEANUP,
    /** Removes an expired quarantined file (ingestion, M3). */
    QUARANTINE_EXPIRY,
    /** Removes a deleted asset version's bytes after its retention window (catalog, M2). */
    VERSION_PURGE
}
