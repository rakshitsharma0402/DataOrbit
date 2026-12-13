package io.github.rakshitsharma0402.dataorbit.ingestion.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.util.UUID;

/** Reads ingestion requests. Permission {@code workspace.read}. */
public interface IngestionQueries {

    /** A request of the context's workspace. */
    IngestionView find(WorkspaceContext context, UUID requestId);

    /** The workspace's requests, newest first, optionally only those in one upload state. */
    Page<IngestionView> list(WorkspaceContext context, UploadState uploadState, PageRequest page);
}
