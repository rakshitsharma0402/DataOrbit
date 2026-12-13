package io.github.rakshitsharma0402.dataorbit.quality.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCategory;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;

/** Stable error codes of quality (specification 05). */
public final class QualityErrors {

    public static final ErrorCode QUALITY_PROFILE_NOT_FOUND =
            new ErrorCode("QUALITY_PROFILE_NOT_FOUND", ErrorCategory.NOT_FOUND, "Quality profile not found");

    private QualityErrors() {
    }
}
