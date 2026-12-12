package io.github.rakshitsharma0402.dataorbit.catalog.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.io.IOException;
import java.io.InputStream;

/**
 * Stores uploaded bytes as a new version of an asset: stream them to storage with counted bytes and
 * SHA-256, check them with the format provider, then register the schema and the version in one short
 * transaction, recording a schema change against the previous version. Content that fails its format
 * check is removed again (verified) and rejected with its issues. Permission {@code asset.write}.
 */
public interface VersionUploads {

    /**
     * @throws VersionContentInvalidException if the content does not match its format and options
     * @throws IOException if the content cannot be read or stored; never reported as invalid content
     */
    VersionView upload(WorkspaceContext context, AssetId assetId, VersionUpload upload, InputStream content)
            throws IOException;
}
