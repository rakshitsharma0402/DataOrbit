package io.github.rakshitsharma0402.dataorbit.kernel.api;

import java.util.Objects;
import java.util.UUID;

/**
 * Common shape of the typed identifiers. Each identifier is its own record type, so a method that
 * takes a {@link WorkspaceId} does not compile when it is given an {@link AccountId}.
 */
public sealed interface TypedId
        permits WorkspaceId, AccountId, AssetId, AssetVersionId, JobId, RunId, PipelineId, EventId,
                CorrelationId, ApplicationRunId {

    /** The identifier's UUID, as stored in PostgreSQL. */
    UUID value();

    /**
     * Parses the canonical 36-character UUID form only. {@link UUID#fromString} also accepts
     * shortened forms such as {@code 1-1-1-1-1}, which would give one identifier several spellings.
     */
    static UUID parseUuid(String text) {
        Objects.requireNonNull(text, "text");
        if (text.length() != 36) {
            throw new IllegalArgumentException("Not a UUID");
        }
        UUID uuid = UUID.fromString(text);
        if (!uuid.toString().equalsIgnoreCase(text)) {
            throw new IllegalArgumentException("Not a UUID");
        }
        return uuid;
    }
}
