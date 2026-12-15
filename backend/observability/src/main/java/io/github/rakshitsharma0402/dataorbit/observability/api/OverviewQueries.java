package io.github.rakshitsharma0402.dataorbit.observability.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;

/** Reads the overview (specification 02, section 2.13). Read-only. */
public interface OverviewQueries {

    int DEFAULT_DAYS = 7;
    int MAX_DAYS = 90;

    /** The workspace's overview over the last {@code days} days (1 to 90). Permission workspace.read. */
    Overview overview(WorkspaceContext context, int days);
}
