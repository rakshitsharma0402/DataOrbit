package io.github.rakshitsharma0402.dataorbit.catalog.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.DataOrbitException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;

/** An expected failure of a catalog command or query, with a safe detail. */
public class CatalogException extends DataOrbitException {

    private static final long serialVersionUID = 1L;

    public CatalogException(ErrorCode errorCode, String safeDetail, ResourceRef resource) {
        super(errorCode, safeDetail, resource);
    }
}
