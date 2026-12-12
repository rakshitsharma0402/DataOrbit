package io.github.rakshitsharma0402.dataorbit.catalog.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCategory;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;

/** Error codes of the catalog (specification 05, section 4). */
public final class CatalogErrors {

    public static final ErrorCode ASSET_NOT_FOUND =
            new ErrorCode("ASSET_NOT_FOUND", ErrorCategory.NOT_FOUND, "Asset not found");
    public static final ErrorCode ASSET_VERSION_NOT_FOUND =
            new ErrorCode("ASSET_VERSION_NOT_FOUND", ErrorCategory.NOT_FOUND, "Asset version not found");
    public static final ErrorCode ASSET_NAME_TAKEN =
            new ErrorCode("ASSET_NAME_TAKEN", ErrorCategory.CONFLICT, "Asset name taken");
    public static final ErrorCode VERSION_IN_USE =
            new ErrorCode("VERSION_IN_USE", ErrorCategory.CONFLICT, "Version in use");
    public static final ErrorCode VERSION_NOT_DOWNLOADABLE =
            new ErrorCode("VERSION_NOT_DOWNLOADABLE", ErrorCategory.CONFLICT, "Version not downloadable");

    private CatalogErrors() {
    }
}
