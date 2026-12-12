package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.identity.api.IdentityErrors;
import io.github.rakshitsharma0402.dataorbit.identity.api.IdentityException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceNotFoundException;

/** Parses identifiers from paths (a malformed one is a resource that does not exist) and bodies. */
final class Ids {

    private Ids() {
    }

    static WorkspaceId workspaceInPath(String text) {
        try {
            return WorkspaceId.parse(text);
        } catch (IllegalArgumentException e) {
            throw new WorkspaceNotFoundException(new WorkspaceId(new java.util.UUID(0, 0)));
        }
    }

    static AccountId accountInPath(String text) {
        try {
            return AccountId.parse(text);
        } catch (IllegalArgumentException e) {
            throw new IdentityException(IdentityErrors.ACCOUNT_NOT_FOUND, "The account does not exist.");
        }
    }

    static AccountId accountInBody(String field, String text) {
        try {
            return AccountId.parse(text);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw InvalidRequestException.field(field, "INVALID", field + " must be a UUID.");
        }
    }
}
