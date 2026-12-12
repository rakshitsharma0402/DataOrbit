package io.github.rakshitsharma0402.dataorbit.identity.api;

import java.time.Duration;
import java.util.Objects;

/** Too many failed sign-ins for the username or the client ({@code 429}, with {@code Retry-After}). */
public final class LoginRateLimitedException extends IdentityException {

    private final transient Duration retryAfter;

    public LoginRateLimitedException(Duration retryAfter) {
        super(IdentityErrors.LOGIN_RATE_LIMITED, "Too many failed sign-ins. Try again later.");
        this.retryAfter = Objects.requireNonNull(retryAfter, "retryAfter");
    }

    /** How long to wait before the next attempt can succeed; at least one second. */
    public Duration retryAfter() {
        return retryAfter;
    }
}
