package io.github.rakshitsharma0402.dataorbit.governance.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.DataOrbitException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;

/** A governance request that cannot be served, with a safe detail. */
public class GovernanceException extends DataOrbitException {

    private static final long serialVersionUID = 1L;

    public GovernanceException(ErrorCode errorCode, String safeDetail) {
        super(errorCode, safeDetail, null);
    }
}
