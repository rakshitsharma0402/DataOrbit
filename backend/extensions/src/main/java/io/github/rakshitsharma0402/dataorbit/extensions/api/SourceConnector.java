package io.github.rakshitsharma0402.dataorbit.extensions.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * A connector that brings data in (versioned SPI, specification 02, section 2.6). It returns
 * streams and never touches DataOrbit tables or storage; the domain that uses it (ingestion) stores
 * its configuration and writes the bytes through {@code storage-api}.
 */
public interface SourceConnector {

    /** What the connector is and can do. */
    ConnectorDescriptor descriptor();

    /** Checks configuration values; returns one error per problem, or none. */
    List<FieldError> validateConfiguration(Map<String, String> configuration);

    /**
     * Opens the source for reading.
     *
     * @throws IOException if the source cannot be opened
     * @throws IllegalArgumentException if the request does not fit the connector (for example no
     *                                  pushed content for a pushed-content connector)
     */
    SourceStream open(SourceRequest request) throws IOException;
}
