package io.github.rakshitsharma0402.dataorbit.ingestion.application;

import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionView;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import java.util.Objects;
import java.util.UUID;

/**
 * A request row with the internal facts the view leaves out.
 *
 * @param view             what callers see
 * @param uploadAttemptId  the current or last upload attempt, or {@code null}
 * @param uploadOwnerRunId the application run that owns an {@code UPLOADING} claim, or {@code null}
 * @param staged           the staged object, for {@code STAGED}
 * @param quarantine       the quarantine object, for {@code QUARANTINED}
 */
public record IngestionRecord(IngestionView view, UUID uploadAttemptId, UUID uploadOwnerRunId, StorageReference staged,
        StorageReference quarantine) {

    public IngestionRecord {
        Objects.requireNonNull(view, "view");
    }
}
