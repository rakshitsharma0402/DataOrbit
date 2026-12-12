package io.github.rakshitsharma0402.dataorbit.kernel.api;

/**
 * The workspace does not exist, or the principal is not a member of it. Both answer the same, so
 * that a non-member cannot learn which workspaces exist (specification 05, section 2.2).
 */
public final class WorkspaceNotFoundException extends DataOrbitException {

    public WorkspaceNotFoundException(WorkspaceId workspaceId) {
        super(KernelErrors.WORKSPACE_NOT_FOUND, "The workspace does not exist.",
                ResourceRef.of("WORKSPACE", workspaceId));
    }
}
