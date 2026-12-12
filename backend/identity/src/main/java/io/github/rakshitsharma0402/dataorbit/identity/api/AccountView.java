package io.github.rakshitsharma0402.dataorbit.identity.api;

import java.time.Instant;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;

/**
 * An account as other modules and the API see it. Never carries the password hash.
 *
 * @param accountId     the account
 * @param username      the login name, as entered when the account was created
 * @param displayName   the name shown in the interface
 * @param platformAdmin whether the account manages accounts and workspaces
 * @param active        false once the account is disabled
 * @param createdAt     when it was created
 */
public record AccountView(AccountId accountId, String username, String displayName, boolean platformAdmin,
        boolean active, Instant createdAt) {
}
