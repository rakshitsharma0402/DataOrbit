package io.github.rakshitsharma0402.dataorbit.delivery.api;

/**
 * What an export delivered. While {@code REQUESTED}, its job's state says whether it is queued,
 * running, retried, cancelled or failed operationally.
 */
public enum ExportState {
    /** Waiting for or being worked on by its job. */
    REQUESTED,
    /** The file was written and verified against the version's size and SHA-256. */
    COMPLETED,
    /** The export cannot be delivered, for example because the stored bytes no longer match. */
    FAILED
}
