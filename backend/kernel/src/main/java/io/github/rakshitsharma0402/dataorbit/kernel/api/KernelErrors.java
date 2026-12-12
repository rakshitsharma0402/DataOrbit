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
    /** {@code If-Match} names an older version of the resource than the current one. */
    public static final ErrorCode STALE_RESOURCE =
            new ErrorCode("STALE_RESOURCE", ErrorCategory.CONFLICT, "Resource changed");
    /** {@code If-Match} is missing where an update requires it. */
    public static final ErrorCode PRECONDITION_REQUIRED =
            new ErrorCode("PRECONDITION_REQUIRED", ErrorCategory.PRECONDITION_REQUIRED, "Precondition required");
    public static final ErrorCode SERVICE_UNAVAILABLE =
            new ErrorCode("SERVICE_UNAVAILABLE", ErrorCategory.UNAVAILABLE, "Service unavailable");

    private KernelErrors() {
    }
}
