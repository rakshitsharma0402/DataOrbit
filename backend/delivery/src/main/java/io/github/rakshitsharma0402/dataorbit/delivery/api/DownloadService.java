package io.github.rakshitsharma0402.dataorbit.delivery.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.util.UUID;

/**
 * Opens bytes for download (specification 02, section 2.12): eligibility is checked, then the stored
 * object is read once and compared with its recorded size and SHA-256 before anything is sent, then
 * {@code delivery.download.served} is recorded. Permission {@code asset.read}.
 */
public interface DownloadService {

    /** An available version's bytes; a deleted or purged version cannot be downloaded. */
    Download openVersion(WorkspaceContext context, AssetId assetId, int versionNumber);

    /** A completed export's file, while the exported version is still available. */
    Download openExport(WorkspaceContext context, UUID exportId);
}
