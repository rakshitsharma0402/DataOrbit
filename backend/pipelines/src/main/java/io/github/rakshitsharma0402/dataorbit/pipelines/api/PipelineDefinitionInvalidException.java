package io.github.rakshitsharma0402.dataorbit.pipelines.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import java.util.List;

/**
 * {@code 422 PIPELINE_DEFINITION_INVALID}: every problem found in steps 1 to 4 of specification 06,
 * section 1, each with the JSON Pointer of what to fix, a stable code and a message.
 */
public final class PipelineDefinitionInvalidException extends PipelineException {

    private static final long serialVersionUID = 1L;

    private final transient List<FieldError> fieldErrors;

    public PipelineDefinitionInvalidException(List<FieldError> fieldErrors) {
        super(PipelineErrors.PIPELINE_DEFINITION_INVALID, "The pipeline definition is invalid.", null);
        this.fieldErrors = List.copyOf(fieldErrors);
    }

    public List<FieldError> fieldErrors() {
        return fieldErrors;
    }
}
