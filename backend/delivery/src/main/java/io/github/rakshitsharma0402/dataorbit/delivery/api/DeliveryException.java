package io.github.rakshitsharma0402.dataorbit.delivery.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.DataOrbitException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;

/** A delivery request that cannot be served, with a safe detail. */
public class DeliveryException extends DataOrbitException {

    private static final long serialVersionUID = 1L;

    public DeliveryException(ErrorCode errorCode, String safeDetail, ResourceRef resource) {
        super(errorCode, safeDetail, resource);
    }
}
