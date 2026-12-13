package io.github.rakshitsharma0402.dataorbit.extensions.api;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Describes a connector.
 *
 * @param connectorId         a stable identifier, such as {@code file-upload}
 * @param displayName         a short name for people
 * @param contractVersion     the version of the connector SPI the connector implements
 * @param direction           source or destination
 * @param capabilities        what it can do
 * @param configurationFields the names of the configuration values it accepts, possibly none
 */
public record ConnectorDescriptor(String connectorId, String displayName, int contractVersion,
        ConnectorDirection direction, Set<ConnectorCapability> capabilities, List<String> configurationFields) {

    /** The version of the connector SPI defined in this package. */
    public static final int CONTRACT_VERSION = 1;

    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9-]{1,62}");

    public ConnectorDescriptor {
        Objects.requireNonNull(connectorId, "connectorId");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(direction, "direction");
        capabilities = Set.copyOf(Objects.requireNonNull(capabilities, "capabilities"));
        configurationFields = List.copyOf(Objects.requireNonNull(configurationFields, "configurationFields"));
        if (!ID.matcher(connectorId).matches()) {
            throw new IllegalArgumentException("connectorId must be a lowercase identifier");
        }
        if (contractVersion < 1) {
            throw new IllegalArgumentException("contractVersion must be positive");
        }
    }
}
