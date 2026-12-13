package io.github.rakshitsharma0402.dataorbit.ingestion.infrastructure;

import io.github.rakshitsharma0402.dataorbit.extensions.api.ConnectorCapability;
import io.github.rakshitsharma0402.dataorbit.extensions.api.ConnectorDescriptor;
import io.github.rakshitsharma0402.dataorbit.extensions.api.ConnectorDirection;
import io.github.rakshitsharma0402.dataorbit.extensions.api.SourceConnector;
import io.github.rakshitsharma0402.dataorbit.extensions.api.SourceRequest;
import io.github.rakshitsharma0402.dataorbit.extensions.api.SourceStream;
import io.github.rakshitsharma0402.dataorbit.ingestion.domain.IngestionRules;
import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The built-in file-upload connector (v2 book 4.4 and 4.13): the client pushes the bytes in the
 * request body. It hands back that stream with a safe label and takes no configuration.
 */
public final class FileUploadConnector implements SourceConnector {

    /** The connector's identifier. */
    public static final String ID = "file-upload";

    private static final ConnectorDescriptor DESCRIPTOR = new ConnectorDescriptor(ID, "File upload",
            ConnectorDescriptor.CONTRACT_VERSION, ConnectorDirection.SOURCE,
            Set.of(ConnectorCapability.PUSHED_CONTENT, ConnectorCapability.CLIENT_CHECKSUM,
                    ConnectorCapability.DECLARED_SIZE, ConnectorCapability.FORMAT_DETECTION),
            List.of());

    @Override
    public ConnectorDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public List<FieldError> validateConfiguration(Map<String, String> configuration) {
        List<FieldError> errors = new ArrayList<>();
        for (String name : configuration.keySet()) {
            errors.add(new FieldError("configuration." + name, "UNKNOWN", "The file-upload connector takes no configuration."));
        }
        return errors;
    }

    @Override
    public SourceStream open(SourceRequest request) {
        if (request.pushedContent() == null) {
            throw new IllegalArgumentException("the file-upload connector needs the pushed content");
        }
        return new SourceStream(request.pushedContent(), label(request.originalName()));
    }

    /** {@code file-upload:<name>}; the name is metadata only. */
    static String label(String originalName) {
        return IngestionRules.sourceLabel(ID, originalName);
    }
}
