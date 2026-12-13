package io.github.rakshitsharma0402.dataorbit.extensions.application;

import io.github.rakshitsharma0402.dataorbit.extensions.api.ConnectorDescriptor;
import io.github.rakshitsharma0402.dataorbit.extensions.api.ConnectorDirection;
import io.github.rakshitsharma0402.dataorbit.extensions.api.ConnectorRegistry;
import io.github.rakshitsharma0402.dataorbit.extensions.api.DestinationConnector;
import io.github.rakshitsharma0402.dataorbit.extensions.api.SourceConnector;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/** An immutable registry of the built-in connectors. Identifiers are unique across both directions. */
public final class DefaultConnectorRegistry implements ConnectorRegistry {

    private final Map<String, SourceConnector> sources = new LinkedHashMap<>();
    private final Map<String, DestinationConnector> destinations = new LinkedHashMap<>();
    private final List<ConnectorDescriptor> descriptors;

    public DefaultConnectorRegistry(List<SourceConnector> sources, List<DestinationConnector> destinations) {
        for (SourceConnector source : sources) {
            ConnectorDescriptor descriptor = check(source.descriptor(), ConnectorDirection.SOURCE);
            this.sources.put(descriptor.connectorId(), source);
        }
        for (DestinationConnector destination : destinations) {
            ConnectorDescriptor descriptor = check(destination.descriptor(), ConnectorDirection.DESTINATION);
            this.destinations.put(descriptor.connectorId(), destination);
        }
        this.descriptors = Stream.concat(
                        this.sources.values().stream().map(SourceConnector::descriptor),
                        this.destinations.values().stream().map(DestinationConnector::descriptor))
                .sorted(Comparator.comparing(ConnectorDescriptor::direction)
                        .thenComparing(ConnectorDescriptor::connectorId))
                .toList();
    }

    private ConnectorDescriptor check(ConnectorDescriptor descriptor, ConnectorDirection expected) {
        if (descriptor.direction() != expected) {
            throw new IllegalArgumentException("connector " + descriptor.connectorId() + " is not a " + expected);
        }
        if (descriptor.contractVersion() != ConnectorDescriptor.CONTRACT_VERSION) {
            throw new IllegalArgumentException("connector " + descriptor.connectorId()
                    + " implements an unsupported contract version " + descriptor.contractVersion());
        }
        if (sources.containsKey(descriptor.connectorId()) || destinations.containsKey(descriptor.connectorId())) {
            throw new IllegalArgumentException("connector " + descriptor.connectorId() + " is registered twice");
        }
        return descriptor;
    }

    @Override
    public List<ConnectorDescriptor> list() {
        return descriptors;
    }

    @Override
    public Optional<ConnectorDescriptor> find(String connectorId) {
        return descriptors.stream().filter(d -> d.connectorId().equals(connectorId)).findFirst();
    }

    @Override
    public Optional<SourceConnector> source(String connectorId) {
        return Optional.ofNullable(sources.get(connectorId));
    }

    @Override
    public Optional<DestinationConnector> destination(String connectorId) {
        return Optional.ofNullable(destinations.get(connectorId));
    }
}
