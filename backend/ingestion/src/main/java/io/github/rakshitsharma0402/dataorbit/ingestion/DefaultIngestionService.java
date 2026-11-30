package io.github.rakshitsharma0402.dataorbit.ingestion;

import java.util.Objects;
import java.util.UUID;

import io.github.rakshitsharma0402.dataorbit.status.NewDataset;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;

/** The Ingestion service over the {@link UploadCommands} persistence port. */
public final class DefaultIngestionService implements IngestionService {

    private final UploadCommands commands;
    private final UploadPolicy policy;

    public DefaultIngestionService(UploadCommands commands, UploadPolicy policy) {
        this.commands = Objects.requireNonNull(commands, "commands");
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    @Override
    public UploadInitializationResult initialize(UploadInitializationRequest request) {
        Objects.requireNonNull(request, "request");
        if (request.declaredSizeBytes() > policy.maxBytes()) {
            throw new UploadTooLargeException(policy.maxBytes());
        }
        UUID datasetId = UUID.randomUUID();
        commands.createInitialized(new NewDataset(datasetId, request.originalFilename(), request.declaredSizeBytes()));
        return new UploadInitializationResult(datasetId);
    }
}
