package io.github.rakshitsharma0402.dataorbit.storage.api;

/** Why a storage operation refused to proceed. Stable values that callers may map to API errors. */
public enum StorageFailure {
    /** The reference belongs to another provider, or its key would leave the storage root. */
    OBJECT_KEY_REJECTED,
    /** The stream held more bytes than the request allowed. */
    SIZE_LIMIT_EXCEEDED,
    /** An object already exists where a new one would be written; it was left untouched. */
    OBJECT_ALREADY_EXISTS
}
