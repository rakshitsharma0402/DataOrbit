package io.github.rakshitsharma0402.dataorbit.kernel.api;

/** Error codes shared by every module (specification 05, section 4). */
public final class KernelErrors {

    public static final ErrorCode INVALID_REQUEST =
            new ErrorCode("INVALID_REQUEST", ErrorCategory.INVALID_REQUEST, "Invalid request");
    public static final ErrorCode UNAUTHENTICATED =
            new ErrorCode("UNAUTHENTICATED", ErrorCategory.UNAUTHENTICATED, "Not signed in");
    public static final ErrorCode FORBIDDEN =
            new ErrorCode("FORBIDDEN", ErrorCategory.FORBIDDEN, "Permission required");
    public static final ErrorCode WORKSPACE_NOT_FOUND =
            new ErrorCode("WORKSPACE_NOT_FOUND", ErrorCategory.NOT_FOUND, "Workspace not found");
    public static final ErrorCode INTERNAL_ERROR =
            new ErrorCode("INTERNAL_ERROR", ErrorCategory.INTERNAL, "Internal error");
    public static final ErrorCode SERVICE_UNAVAILABLE =
            new ErrorCode("SERVICE_UNAVAILABLE", ErrorCategory.UNAVAILABLE, "Service unavailable");

    private KernelErrors() {
    }
}
