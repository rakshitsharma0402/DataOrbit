package io.github.rakshitsharma0402.dataorbit.web.infrastructure;

import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;

import io.github.rakshitsharma0402.dataorbit.identity.api.AuthenticatedSession;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Principal;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;

/**
 * The authenticated session of a request, as {@link ApiSecurityFilter} set it, and the
 * {@link WorkspaceContext} built from it. The workspace always comes from the path, never a body.
 */
public final class CurrentSession {

    static final String ATTRIBUTE = CurrentSession.class.getName() + ".session";

    private CurrentSession() {
    }

    /** The session, if the request has a valid one. */
    public static Optional<AuthenticatedSession> of(HttpServletRequest request) {
        return request.getAttribute(ATTRIBUTE) instanceof AuthenticatedSession session
                ? Optional.of(session) : Optional.empty();
    }

    /** The session of a request to a protected endpoint; the filter guarantees there is one. */
    public static AuthenticatedSession require(HttpServletRequest request) {
        return of(request).orElseThrow(() -> new IllegalStateException("No session on a protected endpoint"));
    }

    /** The signed-in account. */
    public static AccountId account(HttpServletRequest request) {
        return require(request).account().accountId();
    }

    /** The request's correlation ID. */
    public static CorrelationId correlationId(HttpServletRequest request) {
        return CorrelationIdFilter.of(request).orElseGet(CorrelationId::random);
    }

    /** The context for a resource in the given workspace. */
    public static WorkspaceContext workspace(HttpServletRequest request, WorkspaceId workspaceId) {
        return new WorkspaceContext(workspaceId, Principal.account(account(request)), correlationId(request));
    }
}
