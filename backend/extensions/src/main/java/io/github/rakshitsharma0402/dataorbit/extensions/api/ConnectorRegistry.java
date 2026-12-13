package io.github.rakshitsharma0402.dataorbit.extensions.api;

import java.util.List;
import java.util.Optional;

/** The connectors known to this application, built in memory at startup (specification 02, section 2.6). */
public interface ConnectorRegistry {

    /** Every connector's descriptor, ordered by direction and identifier. */
    List<ConnectorDescriptor> list();

    /** A connector's descriptor. */
    Optional<ConnectorDescriptor> find(String connectorId);

    /** A source connector by identifier. */
    Optional<SourceConnector> source(String connectorId);

    /** A destination connector by identifier. */
    Optional<DestinationConnector> destination(String connectorId);
}
