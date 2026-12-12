package io.github.rakshitsharma0402.dataorbit.formats.application;

import io.github.rakshitsharma0402.dataorbit.formats.api.RegisteredSchema;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaChange;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.util.Optional;
import java.util.UUID;

/** Persistence of {@code formats_schemas} and {@code formats_schema_changes}. */
public interface SchemaRepository {

    Optional<RegisteredSchema> findByFingerprint(WorkspaceId workspaceId, String formatId, String fingerprint);

    Optional<RegisteredSchema> find(WorkspaceId workspaceId, UUID schemaId);

    /** Inserts a schema unless the same fingerprint exists; returns whether it was inserted. */
    boolean insertIfAbsent(RegisteredSchema schema, String definitionJson);

    void insertChange(WorkspaceId workspaceId, SchemaChange change);

    Optional<SchemaChange> changeTo(WorkspaceId workspaceId, UUID toVersionId);
}
