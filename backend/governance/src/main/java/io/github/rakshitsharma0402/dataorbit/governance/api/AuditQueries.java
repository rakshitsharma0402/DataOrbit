package io.github.rakshitsharma0402.dataorbit.governance.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.util.List;

/** Reads the audit log (specification 02, section 2.11). Read-only. */
public interface AuditQueries {

    /**
     * The workspace's audit records, newest first. Needs {@code audit.read} (workspace
     * administrators).
     */
    AuditPage list(WorkspaceContext context, AuditFilter filter, PageRequest page);

    /**
     * The platform audit records (those without a workspace: sign-in, sessions and accounts),
     * newest first. Platform administrators only.
     *
     * @throws GovernanceException with {@code FORBIDDEN} for anyone else
     */
    AuditPage listPlatform(AccountId reader, AuditFilter filter, PageRequest page);

    /** The audited actions, for filters. */
    default List<String> actions() {
        return AuditActions.ALL;
    }
}
