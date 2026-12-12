package io.github.rakshitsharma0402.dataorbit.identity.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;

/**
 * Account management. Creating and disabling accounts needs a platform administrator; every account
 * may change its own password.
 */
public interface AccountCommands {

    /**
     * Creates an active account.
     *
     * @throws IdentityException {@code USERNAME_TAKEN}, {@code FORBIDDEN} or {@code INVALID_REQUEST}
     */
    AccountView create(AccountId actor, NewAccount account, CorrelationId correlationId);

    /** Disables an account and revokes all its sessions. Disabling a disabled account changes nothing. */
    AccountView disable(AccountId actor, AccountId accountId, CorrelationId correlationId);

    /** Changes the actor's own password after checking the current one, and revokes all its sessions. */
    void changePassword(AccountId actor, String currentPassword, String newPassword, CorrelationId correlationId);

    /**
     * A new account.
     *
     * @param username      1 to 64 letters, digits, {@code . _ @ -}, starting with a letter or digit
     * @param displayName   1 to 200 characters
     * @param password      12 to 1024 characters
     * @param platformAdmin whether it manages accounts and workspaces
     */
    record NewAccount(String username, String displayName, String password, boolean platformAdmin) {
        @Override
        public String toString() {
            return "NewAccount[username=" + username + ", platformAdmin=" + platformAdmin + "]";
        }
    }
}
