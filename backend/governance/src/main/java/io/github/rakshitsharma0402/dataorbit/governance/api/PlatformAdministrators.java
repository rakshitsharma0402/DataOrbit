package io.github.rakshitsharma0402.dataorbit.governance.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;

/**
 * The port through which governance asks whether an account is an active platform administrator,
 * so that it depends only on kernel. The application wires it to identity.
 */
@FunctionalInterface
public interface PlatformAdministrators {

    boolean isActivePlatformAdministrator(AccountId accountId);
}
