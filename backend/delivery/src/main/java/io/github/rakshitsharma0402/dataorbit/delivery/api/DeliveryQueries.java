package io.github.rakshitsharma0402.dataorbit.delivery.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.util.UUID;

/** Delivery history (specification 02, section 2.12). Permission {@code asset.read}. */
public interface DeliveryQueries {

    /** The workspace's exports, newest first, optionally of one version only. */
    Page<ExportView> list(WorkspaceContext context, AssetVersionId versionId, PageRequest page);

    /** One export of the workspace. */
    ExportView find(WorkspaceContext context, UUID exportId);
}
