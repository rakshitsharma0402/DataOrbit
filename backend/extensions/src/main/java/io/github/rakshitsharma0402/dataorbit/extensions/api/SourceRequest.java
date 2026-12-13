package io.github.rakshitsharma0402.dataorbit.extensions.api;

import java.io.InputStream;
import java.util.Map;
import java.util.Objects;

/**
 * What a source connector is opened with.
 *
 * @param configuration  the validated configuration values; secrets are referenced by name only
 * @param originalName   the client's name for the data (such as a file name), untrusted, or {@code null}
 * @param pushedContent  the bytes the client pushed, for connectors with
 *                       {@link ConnectorCapability#PUSHED_CONTENT}; otherwise {@code null}
 */
public record SourceRequest(Map<String, String> configuration, String originalName, InputStream pushedContent) {

    public SourceRequest {
        configuration = Map.copyOf(Objects.requireNonNull(configuration, "configuration"));
    }
}
