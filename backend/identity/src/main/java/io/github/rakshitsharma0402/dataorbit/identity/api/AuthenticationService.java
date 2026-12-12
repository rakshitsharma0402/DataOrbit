package io.github.rakshitsharma0402.dataorbit.identity.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;

/**
 * Local sign-in with server-side sessions (book section 6.2; specification 02, section 2.1). The web
 * layer is the only caller; no other domain authenticates.
 */
public interface AuthenticationService {

    /**
     * Signs in.
     *
     * @param username      the login name, compared case-insensitively
     * @param password      the password; never logged, stored or returned
     * @param clientAddress the client's address, used only (hashed) for rate limiting
     * @throws LoginRateLimitedException if too many sign-ins failed recently for the name or client
     * @throws IdentityException         {@code INVALID_CREDENTIALS} for a wrong name or password, or a
     *                                   disabled account (the three answer the same)
     */
    NewSession login(String username, String password, String clientAddress, CorrelationId correlationId);

    /**
     * Checks a session token and records activity.
     *
     * @return the session, or a {@link SessionLookup} saying why there is none
     */
    SessionResult authenticate(String token);

    /**
     * Checks a session token without recording activity, for background checks (such as an open
     * live-update connection) that must not keep an idle session alive.
     */
    SessionResult check(String token);

    /** Whether the CSRF token matches the session's, compared in constant time. */
    boolean csrfTokenMatches(String sessionToken, String csrfToken);

    /** Signs out: revokes the session. Unknown or already revoked tokens are ignored. */
    void logout(String token, CorrelationId correlationId);

    /** A session, or why there is none. */
    sealed interface SessionResult {
        /** A valid session. */
        record Valid(AuthenticatedSession session) implements SessionResult {
        }

        /** No valid session. */
        record Invalid(SessionLookup reason) implements SessionResult {
        }
    }
}
