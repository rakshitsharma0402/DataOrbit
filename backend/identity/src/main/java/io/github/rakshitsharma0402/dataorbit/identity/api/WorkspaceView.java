package io.github.rakshitsharma0402.dataorbit.identity.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;

/**
 * A workspace with the caller's role in it.
 *
 * @param workspaceId the workspace
 * @param slug        its URL-safe, unique name
 * @param name        its display name
 * @param isDefault   whether it is the default workspace created by migration
 * @param role        the caller's role
 */
public record WorkspaceView(WorkspaceId workspaceId, String slug, String name, boolean isDefault, Role role) {
}
