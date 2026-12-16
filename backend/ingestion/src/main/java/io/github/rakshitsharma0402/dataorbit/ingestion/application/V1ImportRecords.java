package io.github.rakshitsharma0402.dataorbit.ingestion.application;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** What the V1 data migration (V24) recorded in {@code ingestion_v1_migration} and the requests it made. */
public interface V1ImportRecords {

    /** Whether a V1 migration happened and its stored objects are not verified yet. */
    boolean verificationPending();

    /**
     * The stored objects the migrated requests depend on: the version of each registered request, the
     * quarantined object of each quarantined request, and the staged object of each staged request that
     * has no outcome yet. Expired requests and staged bytes of completed requests have none.
     */
    List<MigratedObject> objectsToVerify();

    /** The IDs of every migrated request (the V1 dataset IDs), the subjects of the migrated tasks. */
    List<UUID> migratedRequestIds();

    /** Records the verification once; false if it was already recorded. */
    boolean markVerified(int objects, Instant now);

    /**
     * One object a migrated request depends on. A registered request names its version, whose facts the
     * catalog holds; the others name the object with the request's own size and SHA-256.
     */
    record MigratedObject(UUID requestId, WorkspaceId workspaceId, AssetVersionId versionId,
            StorageReference reference, Long sizeBytes, String sha256) {
        public MigratedObject {
            Objects.requireNonNull(requestId, "requestId");
            Objects.requireNonNull(workspaceId, "workspaceId");
            if ((versionId == null) == (reference == null)) {
                throw new IllegalArgumentException("a migrated object names a version or a reference");
            }
        }
    }
}
