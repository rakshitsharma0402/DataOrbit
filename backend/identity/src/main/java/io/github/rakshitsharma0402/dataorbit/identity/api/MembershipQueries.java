package io.github.rakshitsharma0402.dataorbit.identity.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;

/** Membership queries. Needs {@code workspace.read}. */
public interface MembershipQueries {

    /** The members of the context's workspace, ordered by username. */
    Page<MemberView> members(WorkspaceContext context, PageRequest page);
}
