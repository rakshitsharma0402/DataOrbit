package io.github.rakshitsharma0402.dataorbit.quality.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.DataOrbitException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;

/** A quality error with a stable code. */
public class QualityException extends DataOrbitException {

    private static final long serialVersionUID = 1L;

    public QualityException(ErrorCode errorCode, String safeDetail, ResourceRef resource) {
        super(errorCode, safeDetail, resource);
    }
}
