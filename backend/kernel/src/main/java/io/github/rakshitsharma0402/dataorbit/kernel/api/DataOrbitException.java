package io.github.rakshitsharma0402.dataorbit.kernel.api;

import java.util.Objects;
import java.util.Optional;

/**
 * Base type of the expected failures that domains report through their contracts. The message is
 * the safe, human-readable {@code detail} of the API error: it must never contain data content,
 * paths, object keys, SQL or secrets.
 */
public abstract class DataOrbitException extends RuntimeException {

    private final transient ErrorCode errorCode;
    private final transient ResourceRef resource;

    protected DataOrbitException(ErrorCode errorCode, String safeDetail, ResourceRef resource) {
        super(Objects.requireNonNull(safeDetail, "safeDetail"), null, false, false);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
        this.resource = resource;
    }

    /** The stable error code. */
    public ErrorCode errorCode() {
        return errorCode;
    }

    /** The resource the error is about, if any. */
    public Optional<ResourceRef> resource() {
        return Optional.ofNullable(resource);
    }
}
