package io.github.rakshitsharma0402.dataorbit.formats.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.util.Optional;
import java.util.UUID;

/**
 * Registers schemas and records schema changes (specification 02, section 2.3). Both run inside the
 * caller's finalize transaction, joining it.
 */
public interface SchemaCommands {

    /**
     * Registers a schema, or returns the workspace's existing one with the same format and fingerprint.
     * Publishes {@code formats.schema.registered} only for a new schema.
     */
    RegisteredSchema register(WorkspaceContext context, String formatId, SchemaDescriptor schema);

    /**
     * Records the change from one version's schema to the next version's, and publishes
     * {@code formats.schema.changed}. Nothing is recorded when both versions share a schema.
     *
     * @return the recorded change, or empty when the schemas are the same
     */
    Optional<SchemaChange> recordChange(WorkspaceContext context, UUID assetId, UUID fromVersionId,
            UUID fromSchemaId, UUID toVersionId, UUID toSchemaId);
}
