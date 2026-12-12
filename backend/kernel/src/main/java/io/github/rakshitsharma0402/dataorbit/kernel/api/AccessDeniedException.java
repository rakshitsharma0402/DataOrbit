package io.github.rakshitsharma0402.dataorbit.kernel.api;

import java.util.Objects;

/** The principal is a member of the workspace but does not hold the permission. */
public final class AccessDeniedException extends DataOrbitException {

    private final transient Permission permission;

    public AccessDeniedException(Permission permission) {
        super(KernelErrors.FORBIDDEN, "This action needs the permission " + permission.code() + ".", null);
        this.permission = Objects.requireNonNull(permission, "permission");
    }

    /** The permission that was missing. */
    public Permission permission() {
        return permission;
    }
}
