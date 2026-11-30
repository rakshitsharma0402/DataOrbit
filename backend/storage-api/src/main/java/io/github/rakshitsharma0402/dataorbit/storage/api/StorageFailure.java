package io.github.rakshitsharma0402.dataorbit.storage.api;

/** Why a storage operation refused to proceed. Stable values that callers may map to API errors. */
public enum StorageFailure {
    /** The reference belongs to another provider, or its key would leave the storage root. */
    OBJECT_KEY_REJECTED,
    /** The stream held more bytes than the request allowed. */
    SIZE_LIMIT_EXCEEDED,
    /** An object already exists where a new one would be written; it was left untouched. */
    OBJECT_ALREADY_EXISTS,
    /** No object exists for the reference. */
    OBJECT_NOT_FOUND,
    /**
     * Reading an object's bytes failed part-way. This is an operational storage failure: it never
     * says anything about the content, so it must not be reported as invalid CSV.
     */
    READ_FAILED,
    /**
     * Bytes did not match the SHA-256 they were expected to have, at the source or at a copy's
     * destination. Nothing was finalized.
     */
    CHECKSUM_MISMATCH
}
