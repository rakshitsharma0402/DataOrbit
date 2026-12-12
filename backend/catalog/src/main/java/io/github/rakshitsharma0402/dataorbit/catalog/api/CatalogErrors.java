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

    public static final ErrorCode CONTENT_INVALID =
            new ErrorCode("CONTENT_INVALID", ErrorCategory.UNPROCESSABLE, "Content does not match its format");
    public static final ErrorCode CONTENT_TOO_LARGE =
            new ErrorCode("CONTENT_TOO_LARGE", ErrorCategory.TOO_LARGE, "Content too large");
    public static final ErrorCode CONTENT_CHECKSUM_MISMATCH =
            new ErrorCode("CONTENT_CHECKSUM_MISMATCH", ErrorCategory.UNPROCESSABLE, "Content checksum mismatch");
    public static final ErrorCode FORMAT_NOT_SUPPORTED =
            new ErrorCode("FORMAT_NOT_SUPPORTED", ErrorCategory.INVALID_REQUEST, "Format not supported");

    private CatalogErrors() {
    }
}
