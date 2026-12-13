package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.UUID;

/**
 * Names a new object inside a workspace by identifiers only (ADR-0018). The storage adapter turns it
 * into an object key under the workspace's prefix; no filename or other user text is ever part of it.
 */
public sealed interface WorkspaceObject permits AssetVersionObject, JobArtifactObject, IngestionUploadObject {

    /** The workspace the object belongs to. */
    UUID workspaceId();

    /**
     * The object's key under the storage root, built from identifiers only (ADR-0018, ADR-0019). Part
     * of the contract, so a domain can name an object it may have written when it reconciles an
     * attempt whose owner is gone, before any reference to it was recorded.
     */
    String objectKey();

    /** Prefix of every workspace object key. */
    String WORKSPACES = "workspaces/";
}
