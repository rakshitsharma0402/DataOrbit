package io.github.rakshitsharma0402.dataorbit.extensions.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.extensions.api.ConnectorCapability;
import io.github.rakshitsharma0402.dataorbit.extensions.api.ConnectorDescriptor;
import io.github.rakshitsharma0402.dataorbit.extensions.api.ConnectorDirection;
import io.github.rakshitsharma0402.dataorbit.extensions.api.SourceConnector;
import io.github.rakshitsharma0402.dataorbit.extensions.api.SourceRequest;
import io.github.rakshitsharma0402.dataorbit.extensions.api.SourceStream;
import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DefaultConnectorRegistryTest {

    @Test
    void listsAndFindsRegisteredSources() {
        DefaultConnectorRegistry registry = new DefaultConnectorRegistry(List.of(source("b-source"), source("a-source")),
                List.of());

        assertThat(registry.list()).extracting(ConnectorDescriptor::connectorId).containsExactly("a-source", "b-source");
        assertThat(registry.find("a-source")).isPresent();
        assertThat(registry.source("b-source")).isPresent();
        assertThat(registry.source("missing")).isEmpty();
        assertThat(registry.destination("a-source")).isEmpty();
    }

    @Test
    void refusesDuplicateIdentifiersAndUnknownContractVersions() {
        assertThatThrownBy(() -> new DefaultConnectorRegistry(List.of(source("same"), source("same")), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        SourceConnector future = new FakeSource(new ConnectorDescriptor("future", "Future", 2,
                ConnectorDirection.SOURCE, Set.of(), List.of()));
        assertThatThrownBy(() -> new DefaultConnectorRegistry(List.of(future), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesASourceThatDescribesItselfAsADestination() {
        SourceConnector wrong = new FakeSource(new ConnectorDescriptor("wrong", "Wrong",
                ConnectorDescriptor.CONTRACT_VERSION, ConnectorDirection.DESTINATION, Set.of(), List.of()));
        assertThatThrownBy(() -> new DefaultConnectorRegistry(List.of(wrong), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static SourceConnector source(String id) {
        return new FakeSource(new ConnectorDescriptor(id, id, ConnectorDescriptor.CONTRACT_VERSION,
                ConnectorDirection.SOURCE, Set.of(ConnectorCapability.PUSHED_CONTENT), List.of()));
    }

    private record FakeSource(ConnectorDescriptor descriptor) implements SourceConnector {

        @Override
        public List<FieldError> validateConfiguration(Map<String, String> configuration) {
            return List.of();
        }

        @Override
        public SourceStream open(SourceRequest request) {
            return new SourceStream(new ByteArrayInputStream(new byte[0]), descriptor.connectorId());
        }
    }
}
