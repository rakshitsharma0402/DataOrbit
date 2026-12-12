package io.github.rakshitsharma0402.dataorbit.catalog.api;

/**
 * The lifecycle of an asset version (book 5.12). It only moves forward: a deleted version keeps its
 * bytes until {@code purgeAfter}; a purged version has no bytes left, but its row stays forever.
 */
public enum VersionState {
    AVAILABLE,
    DELETED,
    PURGED
}
