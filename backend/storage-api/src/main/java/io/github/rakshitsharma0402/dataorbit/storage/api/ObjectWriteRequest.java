package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;

/**
 * Asks Storage to stream a new workspace object (ADR-0018).
 *
 * @param target the object to create; it must not exist yet
 * @param maximumAllowedBytes the cap on actual bytes read from the stream; must be positive
 */
public record ObjectWriteRequest(WorkspaceObject target, long maximumAllowedBytes) {

    public ObjectWriteRequest {
        Objects.requireNonNull(target, "target");
        Checks.requirePositive(maximumAllowedBytes, "maximumAllowedBytes");
    }
}
