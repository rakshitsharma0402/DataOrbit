package io.github.rakshitsharma0402.dataorbit.ingestion;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.DatasetNotFoundException;
import io.github.rakshitsharma0402.dataorbit.status.DatasetUpload;
import io.github.rakshitsharma0402.dataorbit.status.NewDataset;
import io.github.rakshitsharma0402.dataorbit.status.ObjectLocation;
import io.github.rakshitsharma0402.dataorbit.status.StagedUpload;
import io.github.rakshitsharma0402.dataorbit.status.UploadClaim;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;

/**
 * The Ingestion service (handbook chapters 07 and 18).
 *
 * <p>An upload is three regions: a short claim transaction, streaming with no transaction open,
 * and a short commit transaction. Success is returned only after the commit. A failure is settled
 * from evidence, never from a guess (decision BE): after a staging failure, storage is inspected
 * for objects of this attempt. Only if there are none is the claim released; otherwise, or if
 * inspection fails, the dataset is marked RECOVERY_REQUIRED and its bytes are kept. If staging
 * succeeded but the commit fails, the dataset is marked RECOVERY_REQUIRED (UPL-03). Nothing here
 * ever deletes bytes.
 */
public final class DefaultIngestionService implements IngestionService {

    private final UploadCommands commands;
    private final StorageService storage;
    private final UploadPolicy policy;
    private final ApplicationRunId run;

    public DefaultIngestionService(
            UploadCommands commands, StorageService storage, UploadPolicy policy, ApplicationRunId run) {
        this.commands = Objects.requireNonNull(commands, "commands");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.run = Objects.requireNonNull(run, "run");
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

    @Override
    public UploadResult upload(UploadRequest request, InputStream content) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(content, "content");
        UUID datasetId = request.datasetId();
        DatasetUpload dataset = commands.find(datasetId).orElseThrow(() -> new DatasetNotFoundException(datasetId));

        UploadClaim claim = new UploadClaim(datasetId, UUID.randomUUID(), run);
        commands.claim(claim);

        StagingResult staged;
        try {
            staged = storage.stage(
                    new StagingRequest(datasetId, claim.attemptId(), dataset.originalFilename(), policy.maxBytes()),
                    content);
        } catch (IOException | RuntimeException failure) {
            throw settleFailedStaging(claim, failure);
        }

        StorageReference reference = staged.reference();
        try {
            commands.commitStaged(claim, new StagedUpload(
                    new ObjectLocation(reference.provider(), reference.objectKey()),
                    staged.safeFilename(),
                    staged.sizeBytes(),
                    staged.sha256Checksum()));
        } catch (RuntimeException failure) {
            markRecoveryRequired(claim, failure);
            throw new UploadRecoveryRequiredException(datasetId, failure);
        }
        return new UploadResult(datasetId, reference, staged.safeFilename(), staged.sizeBytes(), staged.sha256Checksum());
    }

    /** Releases the claim only if this attempt provably left nothing behind. */
    private RuntimeException settleFailedStaging(UploadClaim claim, Exception failure) {
        UUID datasetId = claim.datasetId();
        boolean leftNothing;
        try {
            leftNothing = storage.inspect(new StorageInspectionRequest(datasetId, List.of())).objects().stream()
                    .noneMatch(object -> claim.attemptId().equals(object.uploadAttemptId()));
        } catch (IOException | RuntimeException inspectionFailure) {
            failure.addSuppressed(inspectionFailure);
            leftNothing = false;
        }
        if (!leftNothing) {
            markRecoveryRequired(claim, failure);
            return new UploadRecoveryRequiredException(datasetId, failure);
        }
        try {
            commands.release(claim);
        } catch (RuntimeException releaseFailure) {
            // The claim stays UPLOADING; startup reconciliation settles it from the same evidence.
            failure.addSuppressed(releaseFailure);
            return new UploadRecoveryRequiredException(datasetId, failure);
        }
        if (failure instanceof StorageException storageFailure
                && storageFailure.failure() == StorageFailure.SIZE_LIMIT_EXCEEDED) {
            return new UploadTooLargeException(policy.maxBytes(), datasetId);
        }
        return new UploadIncompleteException(datasetId, failure);
    }

    /** Best effort: if this fails too, the claim stays UPLOADING for startup reconciliation. */
    private void markRecoveryRequired(UploadClaim claim, Exception failure) {
        try {
            commands.markRecoveryRequired(claim);
        } catch (RuntimeException markFailure) {
            failure.addSuppressed(markFailure);
        }
    }
}
