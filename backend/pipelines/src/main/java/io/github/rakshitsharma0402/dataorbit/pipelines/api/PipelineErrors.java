package io.github.rakshitsharma0402.dataorbit.pipelines.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCategory;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;

/** Error codes of pipelines (specification 05, section 4). */
public final class PipelineErrors {

    public static final ErrorCode PIPELINE_NOT_FOUND =
            new ErrorCode("PIPELINE_NOT_FOUND", ErrorCategory.NOT_FOUND, "Pipeline not found");
    public static final ErrorCode PIPELINE_VERSION_NOT_FOUND =
            new ErrorCode("PIPELINE_VERSION_NOT_FOUND", ErrorCategory.NOT_FOUND, "Pipeline version not found");
    public static final ErrorCode PIPELINE_NAME_TAKEN =
            new ErrorCode("PIPELINE_NAME_TAKEN", ErrorCategory.CONFLICT, "Pipeline name taken");
    public static final ErrorCode PIPELINE_DEFINITION_INVALID =
            new ErrorCode("PIPELINE_DEFINITION_INVALID", ErrorCategory.UNPROCESSABLE, "Pipeline definition invalid");
    public static final ErrorCode PIPELINE_VERSION_INVALID =
            new ErrorCode("PIPELINE_VERSION_INVALID", ErrorCategory.CONFLICT, "Pipeline version invalid");

    private PipelineErrors() {
    }
}
