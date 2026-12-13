package io.github.rakshitsharma0402.dataorbit.ingestion.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCategory;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;

/** Error codes of ingestion (specification 05, section 4). */
public final class IngestionErrors {

    public static final ErrorCode INGESTION_REQUEST_NOT_FOUND =
            new ErrorCode("INGESTION_REQUEST_NOT_FOUND", ErrorCategory.NOT_FOUND, "Ingestion request not found");
    public static final ErrorCode UPLOAD_TOO_LARGE =
            new ErrorCode("UPLOAD_TOO_LARGE", ErrorCategory.TOO_LARGE, "Upload too large");
    public static final ErrorCode UPLOAD_CONFLICT =
            new ErrorCode("UPLOAD_CONFLICT", ErrorCategory.CONFLICT, "Upload conflict");
    public static final ErrorCode UPLOAD_INCOMPLETE =
            new ErrorCode("UPLOAD_INCOMPLETE", ErrorCategory.CONFLICT, "Upload incomplete");
    public static final ErrorCode UPLOAD_RECOVERY_REQUIRED =
            new ErrorCode("UPLOAD_RECOVERY_REQUIRED", ErrorCategory.CONFLICT, "Upload recovery required");
    public static final ErrorCode INGESTION_ALREADY_FINISHED =
            new ErrorCode("INGESTION_ALREADY_FINISHED", ErrorCategory.CONFLICT, "Ingestion already finished");

    private IngestionErrors() {
    }
}
