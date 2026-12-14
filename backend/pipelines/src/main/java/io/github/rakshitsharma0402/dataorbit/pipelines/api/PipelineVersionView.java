package io.github.rakshitsharma0402.dataorbit.pipelines.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PipelineId;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * An immutable pipeline version (specification 06, section 5).
 *
 * @param sourceText       the definition as written, for display
 * @param canonical        the canonical JSON text runs use, or {@code null} for a version that does not parse
 * @param sha256           SHA-256 of the canonical text, or {@code null}
 * @param validationErrors the problems of an invalid draft, empty for a valid version
 * @param graph            the read-only graph of a valid version, or {@code null}
 * @param active           whether this is the pipeline's active version
 */
public record PipelineVersionView(UUID versionId, PipelineId pipelineId, int versionNumber, SourceFormat sourceFormat,
        String sourceText, String canonical, int schemaVersion, String sha256, ValidationState validationState,
        List<FieldError> validationErrors, PipelineGraphView graph, boolean active, AccountId createdBy,
        Instant createdAt) {

    public PipelineVersionView {
        Objects.requireNonNull(versionId, "versionId");
        Objects.requireNonNull(pipelineId, "pipelineId");
        Objects.requireNonNull(sourceFormat, "sourceFormat");
        Objects.requireNonNull(sourceText, "sourceText");
        Objects.requireNonNull(validationState, "validationState");
        validationErrors = List.copyOf(validationErrors);
        Objects.requireNonNull(createdAt, "createdAt");
    }
}
