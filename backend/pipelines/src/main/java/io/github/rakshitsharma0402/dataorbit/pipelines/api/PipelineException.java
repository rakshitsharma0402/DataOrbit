package io.github.rakshitsharma0402.dataorbit.pipelines.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.DataOrbitException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;

/** A pipeline error with a stable code. */
public class PipelineException extends DataOrbitException {

    private static final long serialVersionUID = 1L;

    /** Resource type of a pipeline in errors and events. */
    public static final String PIPELINE = "PIPELINE";
    /** Resource type of a pipeline version. */
    public static final String PIPELINE_VERSION = "PIPELINE_VERSION";

    public PipelineException(ErrorCode errorCode, String safeDetail, ResourceRef resource) {
        super(errorCode, safeDetail, resource);
    }
}
