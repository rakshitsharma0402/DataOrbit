package io.github.rakshitsharma0402.dataorbit.identity.api;

import java.util.List;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;

/** Workspace queries. */
public interface WorkspaceQueries {

    /** The workspaces the account is a member of, with its role in each, ordered by name. */
    List<WorkspaceView> listForAccount(AccountId accountId);

    /** One workspace, with the caller's role. Needs {@code workspace.read}. */
    WorkspaceView find(WorkspaceContext context);
}
