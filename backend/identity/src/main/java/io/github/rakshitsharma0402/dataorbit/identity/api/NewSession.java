package io.github.rakshitsharma0402.dataorbit.identity.api;

import java.util.Objects;

/**
 * The result of a successful sign-in. The token goes into the session cookie and nowhere else; only
 * its SHA-256 is stored.
 *
 * @param token   the random session token
 * @param session the session and its account
 */
public record NewSession(String token, AuthenticatedSession session) {

    public NewSession {
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(session, "session");
    }

    @Override
    public String toString() {
        return "NewSession[" + session + "]";
    }
}
