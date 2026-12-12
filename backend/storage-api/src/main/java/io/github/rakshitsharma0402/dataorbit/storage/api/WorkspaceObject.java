package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.UUID;

/**
 * Names a new object inside a workspace by identifiers only (ADR-0018). The storage adapter turns it
 * into an object key under the workspace's prefix; no filename or other user text is ever part of it.
 */
public sealed interface WorkspaceObject permits AssetVersionObject, JobArtifactObject {

    /** The workspace the object belongs to. */
    UUID workspaceId();
}
