package io.github.rakshitsharma0402.dataorbit.identity.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;

/**
 * A member of a workspace.
 *
 * @param accountId   the account
 * @param username    its login name
 * @param displayName its display name
 * @param role        its role in the workspace
 * @param active      false if the account is disabled
 */
public record MemberView(AccountId accountId, String username, String displayName, Role role, boolean active) {
}
