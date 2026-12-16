package io.github.rakshitsharma0402.dataorbit.ingestion.infrastructure;

import io.github.rakshitsharma0402.dataorbit.ingestion.application.V1ImportRecords;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** {@link V1ImportRecords} with JdbcClient (ADR-0001). Only {@code ingestion_} tables. */
public final class JdbcV1ImportRecords implements V1ImportRecords {

    private final JdbcClient jdbc;

    public JdbcV1ImportRecords(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public boolean verificationPending() {
        return jdbc.sql("SELECT count(*) FROM ingestion_v1_migration WHERE verified_at IS NULL")
                .query(Long.class).single() > 0;
    }

    @Override
    public List<MigratedObject> objectsToVerify() {
        return jdbc.sql("""
                        SELECT request_id, workspace_id, result_version_id,
                               CASE WHEN disposition = 'QUARANTINED' THEN quarantine_provider ELSE staged_provider END AS provider,
                               CASE WHEN disposition = 'QUARANTINED' THEN quarantine_object_key ELSE staged_object_key END AS object_key,
                               size_bytes, sha256
                        FROM ingestion_requests
                        WHERE migrated_from_v1
                          AND (disposition IN ('REGISTERED', 'QUARANTINED')
                               OR (disposition = 'NONE' AND staged_object_key IS NOT NULL))
                        ORDER BY request_id
                        """)
                .query((rs, n) -> {
                    UUID version = rs.getObject("result_version_id", UUID.class);
                    return new MigratedObject(rs.getObject("request_id", UUID.class),
                            new WorkspaceId(rs.getObject("workspace_id", UUID.class)),
                            version == null ? null : new AssetVersionId(version),
                            version == null ? new StorageReference(rs.getString("provider"), rs.getString("object_key")) : null,
                            version == null ? (Long) rs.getObject("size_bytes", Long.class) : null,
                            version == null ? rs.getString("sha256") : null);
                })
                .list();
    }

    @Override
    public List<UUID> migratedRequestIds() {
        return jdbc.sql("SELECT request_id FROM ingestion_requests WHERE migrated_from_v1 ORDER BY request_id")
                .query(UUID.class)
                .list();
    }

    @Override
    public boolean markVerified(int objects, Instant now) {
        return jdbc.sql("UPDATE ingestion_v1_migration SET verified_at = :now, verified_objects = :objects"
                        + " WHERE migration_id = 1 AND verified_at IS NULL")
                .param("now", Timestamp.from(now))
                .param("objects", objects)
                .update() == 1;
    }
}
