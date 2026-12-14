package io.github.rakshitsharma0402.dataorbit.pipelines.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;
import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import java.util.List;

/**
 * A pipeline error with one entry per problem, each with the JSON Pointer of what caused it, answered
 * as {@code fieldErrors}.
 */
public class PipelineFieldException extends PipelineException {

    private static final long serialVersionUID = 1L;

    private final transient List<FieldError> fieldErrors;

    public PipelineFieldException(ErrorCode errorCode, String safeDetail, List<FieldError> fieldErrors) {
        super(errorCode, safeDetail, null);
        this.fieldErrors = List.copyOf(fieldErrors);
    }

    public List<FieldError> fieldErrors() {
        return fieldErrors;
    }
}
