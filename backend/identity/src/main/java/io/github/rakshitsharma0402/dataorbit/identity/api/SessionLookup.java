package io.github.rakshitsharma0402.dataorbit.identity.api;

/** The outcome of checking a session token. */
public enum SessionLookup {
    /** No token, or a token that never belonged to a session. */
    UNKNOWN,
    /** A session that was revoked, timed out or belongs to a disabled account. */
    EXPIRED
}
