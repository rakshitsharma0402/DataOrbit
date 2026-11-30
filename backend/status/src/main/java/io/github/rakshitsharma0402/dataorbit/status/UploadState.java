package io.github.rakshitsharma0402.dataorbit.status;

/**
 * Where a dataset's upload stands (handbook chapters 07 and 12). A separate dimension from the
 * processing-job state and the dataset disposition.
 */
public enum UploadState {
    /** Identity reserved; no bytes yet and no active attempt. */
    INITIALIZED,
    /** One attempt, owned by one run, is streaming bytes. */
    UPLOADING,
    /** Verified bytes and their metadata are recorded. */
    STAGED,
    /** The attempt's evidence is uncertain and must be reconciled before anything else happens. */
    RECOVERY_REQUIRED
}
