package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.io.IOException;
import java.util.Objects;

/**
 * A storage operation refused to proceed for a known reason (see {@link StorageFailure}).
 *
 * <p>It extends {@link IOException}, so every {@link StorageService} method can throw it without
 * changing its signature. Callers that need to tell a refusal from an ordinary I/O failure catch this
 * type first. Messages are for logs: they never contain file contents or full local paths.
 */
public class StorageException extends IOException {

    private static final long serialVersionUID = 1L;

    private final StorageFailure failure;

    /**
     * @param failure why the operation refused
     * @param message a short description, without file contents or full local paths
     */
    public StorageException(StorageFailure failure, String message) {
        super(message);
        this.failure = Objects.requireNonNull(failure, "failure");
    }

    /**
     * @param failure why the operation refused
     * @param message a short description, without file contents or full local paths
     * @param cause the underlying exception
     */
    public StorageException(StorageFailure failure, String message, Throwable cause) {
        super(message, cause);
        this.failure = Objects.requireNonNull(failure, "failure");
    }

    /** Why the operation refused. */
    public StorageFailure failure() {
        return failure;
    }
}
