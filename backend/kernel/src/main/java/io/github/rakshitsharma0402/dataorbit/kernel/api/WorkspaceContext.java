package io.github.rakshitsharma0402.dataorbit.kernel.api;

import java.util.Objects;

/**
 * The context of every command and query on a workspace resource (specification 02, section 1.4):
 * which workspace, who acts, and the correlation ID of the request or operation. Application
 * services check permissions with it through {@link AccessControl} before doing anything else.
 *
 * @param workspaceId   the workspace the resource belongs to
 * @param principal     the acting account, or {@link Principal#SYSTEM}
 * @param correlationId the request's correlation ID, also written to every log line
 */
public record WorkspaceContext(WorkspaceId workspaceId, Principal principal, CorrelationId correlationId) {

    public WorkspaceContext {
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(principal, "principal");
        Objects.requireNonNull(correlationId, "correlationId");
    }

    /** A context for work the system does on its own in a workspace. */
    public static WorkspaceContext system(WorkspaceId workspaceId, CorrelationId correlationId) {
        return new WorkspaceContext(workspaceId, Principal.SYSTEM, correlationId);
    }
}
