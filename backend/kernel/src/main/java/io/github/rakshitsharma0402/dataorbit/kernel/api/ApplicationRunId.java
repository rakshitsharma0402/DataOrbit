package io.github.rakshitsharma0402.dataorbit.kernel.api;

import java.util.Objects;
import java.util.UUID;

/**
 * Identifies one run of the application, from startup to shutdown. It fences job and task claims
 * together with the runtime ownership lock (ADR-0002).
 *
 * @param value a UUID generated at startup
 */
public record ApplicationRunId(UUID value) implements TypedId {

    public ApplicationRunId {
        Objects.requireNonNull(value, "value");
    }

    /** A new random identifier. */
    public static ApplicationRunId random() {
        return new ApplicationRunId(UUID.randomUUID());
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
