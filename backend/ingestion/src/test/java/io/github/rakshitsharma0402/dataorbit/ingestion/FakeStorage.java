package io.github.rakshitsharma0402.dataorbit.ingestion;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import io.github.rakshitsharma0402.dataorbit.storage.api.CleanupResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectEvidence;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRemovalRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingCleanupRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspection;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferResult;

/**
 * A scriptable StorageService for Ingestion's own tests ({@code ingestion} cannot use
 * {@code storage-local}). Every removing or copying operation throws, so a test fails if Ingestion
 * ever tries one.
 */
final class FakeStorage implements StorageService {

    /** What staging does for one request. */
    interface Stager {
        StagingResult stage(StagingRequest request, InputStream source) throws IOException;
    }

    /** What inspection reports for the last staging request. */
    interface Inspector {
        List<ObjectEvidence> inspect(StagingRequest lastStaged) throws IOException;
    }

    final List<StagingRequest> staged = new ArrayList<>();
    Stager stager = FakeStorage::readAndHash;
    Inspector inspector = last -> List.of();
    int inspections;

    @Override
    public StagingResult stage(StagingRequest request, InputStream source) throws IOException {
        staged.add(request);
        return stager.stage(request, source);
    }

    @Override
    public io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteResult write(io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteRequest request, java.io.InputStream source) {
        throw new UnsupportedOperationException("not used by these tests");
    }

    @Override
    public io.github.rakshitsharma0402.dataorbit.storage.api.CleanupResult remove(io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedRemovalRequest request) {
        throw new UnsupportedOperationException("not used by these tests");
    }

    @Override
    public io.github.rakshitsharma0402.dataorbit.storage.api.ObjectEvidence inspectObject(io.github.rakshitsharma0402.dataorbit.storage.api.ObjectInspectionRequest request) {
        throw new UnsupportedOperationException("not used by these tests");
    }

    @Override
    public StorageInspection inspect(StorageInspectionRequest request) throws IOException {
        inspections++;
        return new StorageInspection(request.datasetId(), inspector.inspect(staged.getLast()));
    }

    static StorageReference stagedKey(StagingRequest request) {
        return new StorageReference("local", "staging/" + request.datasetId() + "/" + request.uploadAttemptId() + ".csv");
    }

    static StagingResult readAndHash(StagingRequest request, InputStream source) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            long size = 0;
            int n;
            while ((n = source.read(buffer)) != -1) {
                digest.update(buffer, 0, n);
                size += n;
            }
            return new StagingResult(request.datasetId(), stagedKey(request), "safe.csv", size,
                    HexFormat.of().formatHex(digest.digest()));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public StorageReadResult open(StorageReadRequest request) {
        throw new UnsupportedOperationException("Ingestion never reads stored objects");
    }

    @Override
    public VerifiedTransferResult transfer(VerifiedTransferRequest request) {
        throw new UnsupportedOperationException("Ingestion never transfers");
    }

    @Override
    public QuarantineResult quarantine(QuarantineRequest request) {
        throw new UnsupportedOperationException("Ingestion never quarantines");
    }

    @Override
    public CleanupResult cleanupStaging(StagingCleanupRequest request) {
        throw new UnsupportedOperationException("Ingestion never deletes");
    }

    @Override
    public CleanupResult removeQuarantinedObject(QuarantineRemovalRequest request) {
        throw new UnsupportedOperationException("Ingestion never deletes");
    }
}
