package io.github.rakshitsharma0402.dataorbit.pipelines.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import java.util.List;

/** The result of checking a definition without storing it. */
public record ValidationResult(boolean valid, String name, String sha256, List<FieldError> errors,
        PipelineGraphView graph) {

    public ValidationResult {
        errors = List.copyOf(errors);
    }
}
