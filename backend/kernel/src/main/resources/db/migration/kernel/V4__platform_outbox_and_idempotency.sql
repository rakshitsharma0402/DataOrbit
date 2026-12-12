-- V2 M1 (#97, #98): tables owned by the kernel module (specification 03, section 3.8).

-- Transactional outbox (specification 02, section 3; specification 05, section 5). Each domain writes
-- its events here in the transaction of the change; the relay delivers them in event_sequence order
-- and sets published_at once every listener has handled the event.
CREATE TABLE platform_outbox (
    event_id        UUID        PRIMARY KEY,
    event_sequence  BIGINT      GENERATED ALWAYS AS IDENTITY,
    event_type      TEXT        NOT NULL,
    schema_version  INTEGER     NOT NULL,
    workspace_id    UUID,                               -- NULL for platform events
    occurred_at     TIMESTAMPTZ NOT NULL,
    payload         JSONB       NOT NULL,               -- the event envelope, without the sequence
    published_at    TIMESTAMPTZ,
    CONSTRAINT platform_outbox_sequence_unique UNIQUE (event_sequence),
    CONSTRAINT platform_outbox_type_format CHECK (event_type ~ '^[a-z]+(-[a-z]+)*(\.[a-z]+(-[a-z]+)*){2}$'),
    CONSTRAINT platform_outbox_schema_version_positive CHECK (schema_version >= 1),
    CONSTRAINT platform_outbox_payload_size CHECK (octet_length(payload::text) <= 32768)
);
CREATE INDEX platform_outbox_unpublished ON platform_outbox (event_sequence) WHERE published_at IS NULL;
CREATE INDEX platform_outbox_published ON platform_outbox (published_at) WHERE published_at IS NOT NULL;

-- Stored responses for Idempotency-Key replays (specification 05, section 2.5), kept 24 hours.
CREATE TABLE platform_idempotency_keys (
    account_id       UUID        NOT NULL,
    idempotency_key  UUID        NOT NULL,
    request_hash     TEXT        NOT NULL,
    response_status  INTEGER     NOT NULL,
    response_body    JSONB,
    created_at       TIMESTAMPTZ NOT NULL,
    expires_at       TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (account_id, idempotency_key),
    CONSTRAINT platform_idempotency_keys_hash_format CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT platform_idempotency_keys_status_range CHECK (response_status BETWEEN 200 AND 599),
    CONSTRAINT platform_idempotency_keys_body_size CHECK (response_body IS NULL OR octet_length(response_body::text) <= 65536),
    CONSTRAINT platform_idempotency_keys_expiry_after_creation CHECK (expires_at > created_at)
);
CREATE INDEX platform_idempotency_keys_expiry ON platform_idempotency_keys (expires_at);
