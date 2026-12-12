package io.github.rakshitsharma0402.dataorbit.kernel.infrastructure;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.IdempotencyStore;

/** {@link IdempotencyStore} on {@code platform_idempotency_keys}. */
public final class JdbcIdempotencyStore implements IdempotencyStore {

    private final JdbcClient jdbc;

    public JdbcIdempotencyStore(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public Optional<StoredResponse> find(AccountId accountId, UUID key, Instant now) {
        return jdbc.sql("""
                SELECT request_hash, response_status, response_body::text AS body FROM platform_idempotency_keys
                WHERE account_id = :account AND idempotency_key = :key AND expires_at > :now
                """)
                .param("account", accountId.value()).param("key", key).param("now", Timestamp.from(now))
                .query((rs, row) -> new StoredResponse(rs.getString("request_hash"), rs.getInt("response_status"),
                        rs.getString("body")))
                .optional();
    }

    @Override
    public void save(AccountId accountId, UUID key, StoredResponse response, Instant now, Duration timeToLive) {
        // An expired row for the same key is replaced; a live one is kept.
        jdbc.sql("""
                INSERT INTO platform_idempotency_keys (account_id, idempotency_key, request_hash, response_status,
                                                       response_body, created_at, expires_at)
                VALUES (:account, :key, :hash, :status, CAST(:body AS JSONB), :now, :expires)
                ON CONFLICT (account_id, idempotency_key) DO UPDATE
                SET request_hash = EXCLUDED.request_hash, response_status = EXCLUDED.response_status,
                    response_body = EXCLUDED.response_body, created_at = EXCLUDED.created_at,
                    expires_at = EXCLUDED.expires_at
                WHERE platform_idempotency_keys.expires_at <= EXCLUDED.created_at
                """)
                .param("account", accountId.value()).param("key", key).param("hash", response.requestHash())
                .param("status", response.status()).param("body", response.body())
                .param("now", Timestamp.from(now)).param("expires", Timestamp.from(now.plus(timeToLive)))
                .update();
    }

    @Override
    public int removeExpired(Instant now) {
        return jdbc.sql("DELETE FROM platform_idempotency_keys WHERE expires_at <= :now")
                .param("now", Timestamp.from(now)).update();
    }
}
