package io.github.rakshitsharma0402.dataorbit.kernel.api;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Stored responses for {@code Idempotency-Key} replays (specification 05, section 2.5), in
 * {@code platform_idempotency_keys}. Only the web layer uses it.
 */
public interface IdempotencyStore {

    /**
     * A stored response.
     *
     * @param requestHash SHA-256 (hex) of the request it answered
     * @param status      the HTTP status
     * @param body        the stored JSON document (headers and body), or {@code null}
     */
    record StoredResponse(String requestHash, int status, String body) {
    }

    /** The unexpired response stored for the account and key. */
    Optional<StoredResponse> find(AccountId accountId, UUID key, Instant now);

    /** Stores a response; a response already stored for the key is kept. */
    void save(AccountId accountId, UUID key, StoredResponse response, Instant now, Duration timeToLive);

    /** Removes expired responses. */
    int removeExpired(Instant now);
}
