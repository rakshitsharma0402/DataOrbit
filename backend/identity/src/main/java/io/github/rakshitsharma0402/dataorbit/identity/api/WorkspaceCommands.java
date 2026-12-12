package io.github.rakshitsharma0402.dataorbit.identity.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;

/** Workspace management. Creating a workspace needs a platform administrator. */
public interface WorkspaceCommands {

    /**
     * Creates a workspace; the actor becomes its first administrator.
     *
     * @param slug 1 to 63 lower-case letters, digits and hyphens, starting with a letter or digit
     * @param name 1 to 200 characters
     */
    WorkspaceView create(AccountId actor, String slug, String name, CorrelationId correlationId);
}
