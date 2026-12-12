package io.github.rakshitsharma0402.dataorbit.identity.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCategory;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;

/** Error codes of the identity domain (specification 05, section 4). */
public final class IdentityErrors {

    public static final ErrorCode INVALID_CREDENTIALS =
            new ErrorCode("INVALID_CREDENTIALS", ErrorCategory.UNAUTHENTICATED, "Sign-in failed");
    public static final ErrorCode SESSION_EXPIRED =
            new ErrorCode("SESSION_EXPIRED", ErrorCategory.UNAUTHENTICATED, "Session expired");
    public static final ErrorCode CSRF_TOKEN_INVALID =
            new ErrorCode("CSRF_TOKEN_INVALID", ErrorCategory.FORBIDDEN, "CSRF token missing or invalid");
    public static final ErrorCode LOGIN_RATE_LIMITED =
            new ErrorCode("LOGIN_RATE_LIMITED", ErrorCategory.RATE_LIMITED, "Too many failed sign-ins");
    public static final ErrorCode ACCOUNT_NOT_FOUND =
            new ErrorCode("ACCOUNT_NOT_FOUND", ErrorCategory.NOT_FOUND, "Account not found");
    public static final ErrorCode USERNAME_TAKEN =
            new ErrorCode("USERNAME_TAKEN", ErrorCategory.CONFLICT, "Username taken");
    public static final ErrorCode WORKSPACE_SLUG_TAKEN =
            new ErrorCode("WORKSPACE_SLUG_TAKEN", ErrorCategory.CONFLICT, "Workspace slug taken");
    public static final ErrorCode MEMBERSHIP_NOT_FOUND =
            new ErrorCode("MEMBERSHIP_NOT_FOUND", ErrorCategory.NOT_FOUND, "Membership not found");
    public static final ErrorCode MEMBERSHIP_EXISTS =
            new ErrorCode("MEMBERSHIP_EXISTS", ErrorCategory.CONFLICT, "Already a member");
    public static final ErrorCode LAST_ADMINISTRATOR =
            new ErrorCode("LAST_ADMINISTRATOR", ErrorCategory.CONFLICT, "Last administrator");

    private IdentityErrors() {
    }
}
