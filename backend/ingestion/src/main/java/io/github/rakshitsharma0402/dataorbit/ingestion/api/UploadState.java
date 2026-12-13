package io.github.rakshitsharma0402.dataorbit.ingestion.api;

/** Where the bytes of an ingestion request are (V1 upload state, kept; specification 04). */
public enum UploadState {
    /** No bytes yet. */
    INITIALIZED,
    /** An upload attempt is streaming bytes to staging. */
    UPLOADING,
    /** The bytes are staged with their size and SHA-256. */
    STAGED,
    /** An upload attempt left evidence that cannot be explained; nothing is removed until review. */
    RECOVERY_REQUIRED
}
