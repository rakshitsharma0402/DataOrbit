package io.github.rakshitsharma0402.dataorbit.kernel.api;

import java.util.Objects;

/**
 * Who acts: a signed-in account, or the system itself (schedules, recovery and maintenance).
 */
public sealed interface Principal {

    /** The system principal, used for work that no account started. */
    Principal SYSTEM = new SystemPrincipal();

    /** The acting principal for an account. */
    static Principal account(AccountId accountId) {
        return new AccountPrincipal(accountId);
    }

    /**
     * A signed-in account.
     *
     * @param accountId the account
     */
    record AccountPrincipal(AccountId accountId) implements Principal {
        public AccountPrincipal {
            Objects.requireNonNull(accountId, "accountId");
        }
    }

    /** The system itself. Use {@link Principal#SYSTEM}. */
    record SystemPrincipal() implements Principal {
    }
}
