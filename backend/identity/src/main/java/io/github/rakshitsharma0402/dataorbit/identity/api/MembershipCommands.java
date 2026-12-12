package io.github.rakshitsharma0402.dataorbit.identity.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;

/**
 * Membership of the context's workspace. Every command needs {@code members.manage}. A workspace
 * always keeps at least one administrator.
 */
public interface MembershipCommands {

    /** Adds an active account with a role. */
    MemberView add(WorkspaceContext context, AccountId accountId, Role role);

    /** Changes a member's role. */
    MemberView changeRole(WorkspaceContext context, AccountId accountId, Role role);

    /** Removes a member. */
    void remove(WorkspaceContext context, AccountId accountId);
}
