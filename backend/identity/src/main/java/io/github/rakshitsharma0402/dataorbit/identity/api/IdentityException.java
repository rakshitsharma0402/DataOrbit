package io.github.rakshitsharma0402.dataorbit.identity.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.DataOrbitException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;

/** An expected failure of an identity command, with one of the {@link IdentityErrors} codes. */
public class IdentityException extends DataOrbitException {

    public IdentityException(ErrorCode code, String safeDetail) {
        super(code, safeDetail, null);
    }

    public IdentityException(ErrorCode code, String safeDetail, ResourceRef resource) {
        super(code, safeDetail, resource);
    }
}
