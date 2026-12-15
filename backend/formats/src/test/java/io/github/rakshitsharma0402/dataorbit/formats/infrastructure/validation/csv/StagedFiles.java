package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv;

import io.github.rakshitsharma0402.dataorbit.storage.api.CleanupResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRemovalRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingCleanupRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspection;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferResult;
import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * A test {@link StorageService} that serves one staged object from memory or a generator, and
 * records whether the validator closed it. Every other operation is unsupported: validation only
 * reads.
 */
final class StagedFiles implements StorageService {

    static final UUID DATASET = UUID.fromString("0b7e3c1e-6a8f-4c2e-9d55-0f2a4a3f9b10");
    static final StorageReference STAGED =
            new StorageReference("local", "staging/" + DATASET + "/5f1d2c3b-7e8a-4b9c-8d0e-1f2a3b4c5d6e.csv");

    private final Supplier<InputStream> content;
    private final long sizeBytes;
    private int opened;
    private int closed;

    private StagedFiles(Supplier<InputStream> content, long sizeBytes) {
        this.content = content;
        this.sizeBytes = sizeBytes;
    }

    static StagedFiles of(byte[] bytes) {
        return new StagedFiles(() -> new ByteArrayInputStream(bytes), bytes.length);
    }

    static StagedFiles of(Supplier<InputStream> generator, long sizeBytes) {
        return new StagedFiles(generator, sizeBytes);
    }

    int opened() {
        return opened;
    }

    boolean allClosed() {
        return opened > 0 && closed == opened;
    }

    @Override
    public StorageReadResult open(StorageReadRequest request) throws IOException {
        if (!request.reference().equals(STAGED)) {
            throw new StorageException(StorageFailure.OBJECT_NOT_FOUND, "no such object");
        }
        opened++;
        InputStream tracked = new FilterInputStream(content.get()) {
            private boolean done;

            @Override
            public void close() throws IOException {
                if (!done) {
                    done = true;
                    closed++;
                }
                super.close();
            }
        };
        return new StorageReadResult(tracked, sizeBytes, "staged.csv");
    }

    @Override
    public StagingResult stage(StagingRequest request, InputStream source) {
        throw new UnsupportedOperationException();
    }

    @Override
    public VerifiedTransferResult transfer(VerifiedTransferRequest request) {
        throw new UnsupportedOperationException();
    }

    @Override
    public QuarantineResult quarantine(QuarantineRequest request) {
        throw new UnsupportedOperationException();
    }

    @Override
    public CleanupResult cleanupStaging(StagingCleanupRequest request) {
        throw new UnsupportedOperationException();
    }

    @Override
    public CleanupResult removeQuarantinedObject(QuarantineRemovalRequest request) {
        throw new UnsupportedOperationException();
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
    public StorageInspection inspect(StorageInspectionRequest request) {
        throw new UnsupportedOperationException();
    }
}
