package io.github.rakshitsharma0402.dataorbit.status;

/** The kinds of durable maintenance work (handbook chapter 13). */
public enum MaintenanceTaskType {
    /** Remove the staged source after its outcome is committed and its retained copy verified. */
    STAGING_CLEANUP,
    /** Remove an expired quarantine object and record the dataset as EXPIRED. */
    QUARANTINE_EXPIRY
}
