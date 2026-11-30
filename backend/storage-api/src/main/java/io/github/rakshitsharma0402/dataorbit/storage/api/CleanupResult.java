package io.github.rakshitsharma0402.dataorbit.storage.api;

/** Outcome of an authorized removal (handbook chapter 10). Both outcomes are success. */
public enum CleanupResult {
    /** The object existed, matched the authorization and was removed. */
    REMOVED,
    /** The object was already gone; repeating an authorized cleanup is not an error. */
    ALREADY_ABSENT
}
