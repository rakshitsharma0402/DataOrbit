package io.github.rakshitsharma0402.dataorbit.extensions.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.Map;

/**
 * A connector that takes data out (versioned SPI, specification 02, section 2.6). Delivery (M5)
 * registers the first one; like a source, it works on streams and never touches DataOrbit tables.
 */
public interface DestinationConnector {

    /** What the connector is and can do. */
    ConnectorDescriptor descriptor();

    /** Checks configuration values; returns one error per problem, or none. */
    List<FieldError> validateConfiguration(Map<String, String> configuration);

    /**
     * Opens the destination for writing. The caller writes and closes the stream; closing completes
     * the delivery.
     */
    OutputStream open(Map<String, String> configuration) throws IOException;
}
