package io.github.rakshitsharma0402.dataorbit.delivery.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCategory;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;

/** Error codes of delivery (specification 05, section 2.2). */
public final class DeliveryErrors {

    public static final ErrorCode EXPORT_NOT_FOUND =
            new ErrorCode("EXPORT_NOT_FOUND", ErrorCategory.NOT_FOUND, "Export not found");

    public static final ErrorCode EXPORT_NOT_DOWNLOADABLE =
            new ErrorCode("EXPORT_NOT_DOWNLOADABLE", ErrorCategory.CONFLICT, "Export not downloadable");

    /** The stored bytes no longer match their recorded size and SHA-256; nothing is sent (closes V1 L13). */
    public static final ErrorCode STORED_OBJECT_CHANGED =
            new ErrorCode("STORED_OBJECT_CHANGED", ErrorCategory.CONFLICT, "Stored object changed");

    private DeliveryErrors() {
    }
}
