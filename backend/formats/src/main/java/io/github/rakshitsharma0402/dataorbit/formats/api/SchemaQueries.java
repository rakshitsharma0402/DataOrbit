package io.github.rakshitsharma0402.dataorbit.formats.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.util.Optional;
import java.util.UUID;

/** Reads registered schemas and changes (specification 02, section 2.3). */
public interface SchemaQueries {

    /** A schema of the context's workspace. */
    Optional<RegisteredSchema> find(WorkspaceContext context, UUID schemaId);

    /** The change recorded for a version, compared with the version before it. */
    Optional<SchemaChange> changeTo(WorkspaceContext context, UUID versionId);

    /** The difference between two schemas of the context's workspace. */
    SchemaChange.Summary compare(WorkspaceContext context, UUID fromSchemaId, UUID toSchemaId);
}
