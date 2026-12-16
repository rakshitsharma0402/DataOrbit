package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation;

import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import java.util.Objects;
import java.util.UUID;

/**
 * Asks a {@link FileValidator} to validate one dataset's staged file (handbook chapter 08).
 *
 * <p>The file is named by a provider-independent {@link StorageReference}, never a filesystem path;
 * the validator opens it through the Storage API.
 *
 * @param datasetId the dataset whose file is validated
 * @param stagedReference the staged object to read
 */
public record ValidationRequest(UUID datasetId, StorageReference stagedReference) {

    public ValidationRequest {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(stagedReference, "stagedReference");
    }
}
