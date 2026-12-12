package io.github.rakshitsharma0402.dataorbit.identity.api;

import java.time.Instant;
import java.util.Objects;

/**
 * A valid session and its account.
 *
 * @param account   the signed-in account
 * @param csrfToken the token unsafe requests must send in {@code X-CSRF-Token}
 * @param expiresAt when the session ends at the latest
 */
public record AuthenticatedSession(AccountView account, String csrfToken, Instant expiresAt) {

    public AuthenticatedSession {
        Objects.requireNonNull(account, "account");
        Objects.requireNonNull(csrfToken, "csrfToken");
        Objects.requireNonNull(expiresAt, "expiresAt");
    }

    @Override
    public String toString() {
        return "AuthenticatedSession[account=" + account.accountId() + ", expiresAt=" + expiresAt + "]";
    }
}
