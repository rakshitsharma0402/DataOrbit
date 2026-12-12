package io.github.rakshitsharma0402.dataorbit.kernel.api;

/**
 * Authorization port (specification 01, section 3; specification 02, section 1.4). Every application
 * service calls {@link #require} before it reads or changes a workspace resource. The
 * {@code identity} module implements it; no other domain implements authentication or checks roles.
 */
public interface AccessControl {

    /**
     * Checks that the context's principal holds the permission in the context's workspace.
     *
     * @param context    the workspace and the acting principal
     * @param permission the permission the operation needs
     * @throws WorkspaceNotFoundException if the workspace does not exist or the principal is not a
     *                                    member of it, so that its existence is not revealed
     * @throws AccessDeniedException      if the principal is a member without the permission
     */
    void require(WorkspaceContext context, Permission permission);

    /** Whether the principal holds the permission, without throwing. */
    boolean allows(WorkspaceContext context, Permission permission);
}
