package io.github.rakshitsharma0402.dataorbit.identity.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;

/** Account queries. Listing all accounts needs a platform administrator. */
public interface AccountQueries {

    /** All accounts, ordered by username. */
    Page<AccountView> list(AccountId actor, PageRequest page);

    /** Whether the account exists, is active and is a platform administrator. */
    boolean isActivePlatformAdministrator(AccountId accountId);
}
