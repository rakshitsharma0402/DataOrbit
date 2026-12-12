package io.github.rakshitsharma0402.dataorbit.formats.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A registered, immutable schema of a workspace (specification 02, section 2.3).
 *
 * @param schemaId    its ID
 * @param workspaceId its workspace
 * @param formatId    the format whose files it describes
 * @param fingerprint SHA-256 of its canonical definition
 * @param schema      its fields
 * @param createdAt   when it was first registered
 */
public record RegisteredSchema(UUID schemaId, WorkspaceId workspaceId, String formatId, String fingerprint,
        SchemaDescriptor schema, Instant createdAt) {

    public RegisteredSchema {
        Objects.requireNonNull(schemaId, "schemaId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(formatId, "formatId");
        Objects.requireNonNull(fingerprint, "fingerprint");
        Objects.requireNonNull(schema, "schema");
        Objects.requireNonNull(createdAt, "createdAt");
    }
}
