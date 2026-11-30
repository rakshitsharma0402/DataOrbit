package io.github.rakshitsharma0402.dataorbit.storage.local;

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
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/**
 * The V1 storage adapter: objects are files beneath one local storage root (handbook chapter 10).
 *
 * <p>The root is supplied by the application at construction; this module never reads
 * configuration. Every key-to-path conversion goes through {@link ObjectPaths}.
 */
public final class LocalStorageService implements StorageService {

    /** Bytes read from a source and written to disk per step. Memory use does not grow with file size. */
    static final int BUFFER_BYTES = 64 * 1024;

    static final String PART_SUFFIX = ".part";

    private final ObjectPaths paths;

    /**
     * @param storageRoot absolute path to an existing directory that this backend alone owns
     * @throws IllegalArgumentException if the root is relative or not an existing directory
     * @throws IOException if the root cannot be resolved
     */
    public LocalStorageService(Path storageRoot) throws IOException {
        this.paths = new ObjectPaths(storageRoot);
    }

    /** The finalized staging key for an upload attempt (ADR-0003). Built from identifiers only. */
    static String stagedKey(UUID datasetId, UUID uploadAttemptId) {
        return "staging/" + datasetId + "/" + uploadAttemptId + ".csv";
    }

    /**
     * {@inheritDoc}
     *
     * <p>Writes {@code staging/{datasetId}/{attemptId}.csv.part} (created new, never reused), copies
     * the source in {@value #BUFFER_BYTES}-byte steps while counting bytes and computing SHA-256, stops
     * reading as soon as the cap is exceeded, forces the bytes to disk, then renames the file to its
     * final name. A final name therefore always means a complete write. If anything fails, the
     * {@code .part} file this call created is removed; nothing else is ever deleted.
     *
     * @throws StorageException {@link StorageFailure#SIZE_LIMIT_EXCEEDED} if the source holds more than
     *     {@code maximumAllowedBytes}; {@link StorageFailure#OBJECT_ALREADY_EXISTS} if this attempt's
     *     temporary or final object already exists (it is left untouched); {@link
     *     StorageFailure#OBJECT_KEY_REJECTED} if the staging location is unsafe
     */
    @Override
    public StagingResult stage(StagingRequest request, InputStream source) throws IOException {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(source, "source");

        String key = stagedKey(request.datasetId(), request.uploadAttemptId());
        StorageReference finalReference = ObjectPaths.reference(key);
        Path part = paths.resolveForWrite(ObjectPaths.reference(key + PART_SUFFIX));
        Path target = paths.resolveExisting(finalReference);
        requireAbsent(target);

        FileChannel channel;
        try {
            channel = FileChannel.open(
                    part, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        } catch (FileAlreadyExistsException e) {
            throw new StorageException(
                    StorageFailure.OBJECT_ALREADY_EXISTS, "a temporary object for this upload attempt already exists", e);
        }

        // From here on, the .part file exists because this call created it, so it is safe to remove.
        try {
            MessageDigest digest = sha256();
            long sizeBytes;
            try (channel) {
                sizeBytes = copy(source, channel, digest, request.maximumAllowedBytes());
                channel.force(true);
            }
            requireAbsent(target);
            Files.move(part, target, StandardCopyOption.ATOMIC_MOVE);
            return new StagingResult(
                    request.datasetId(),
                    finalReference,
                    SafeFilenames.sanitize(request.originalFilename()),
                    sizeBytes,
                    HexFormat.of().formatHex(digest.digest()));
        } catch (Throwable failure) {
            removeOwnTemporary(part, failure);
            throw failure;
        }
    }

    /**
     * Copies at most {@code cap + 1} bytes, so an oversized source is detected without reading the
     * rest of it.
     */
    private static long copy(InputStream source, FileChannel channel, MessageDigest digest, long cap)
            throws IOException {
        byte[] buffer = new byte[BUFFER_BYTES];
        ByteBuffer wrapper = ByteBuffer.wrap(buffer);
        long total = 0;
        while (true) {
            long remaining = cap - total;
            int toRead = remaining >= buffer.length ? buffer.length : (int) remaining + 1;
            int read = source.read(buffer, 0, toRead);
            if (read == -1) {
                return total;
            }
            total += read;
            if (total > cap) {
                throw new StorageException(
                        StorageFailure.SIZE_LIMIT_EXCEEDED, "upload is larger than the maximum allowed size");
            }
            digest.update(buffer, 0, read);
            wrapper.clear().limit(read);
            while (wrapper.hasRemaining()) {
                channel.write(wrapper);
            }
        }
    }

    /**
     * Refuses to finalize onto an existing object. Java's atomic move may replace an existing file on
     * POSIX systems, so the check is explicit. Attempt IDs are fresh UUIDs and one backend owns the
     * root (ADR-0002), so nothing can appear between this check and the move.
     */
    private static void requireAbsent(Path target) throws StorageException {
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new StorageException(
                    StorageFailure.OBJECT_ALREADY_EXISTS, "a finalized object for this upload attempt already exists");
        }
    }

    private static void removeOwnTemporary(Path part, Throwable failure) {
        try {
            Files.deleteIfExists(part);
        } catch (IOException e) {
            // Left in place; inspection reports it as TEMPORARY for reconciliation.
            failure.addSuppressed(e);
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java runtime must provide SHA-256", e);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>Opens finalized objects only; a {@code .part} key is refused. The size comes from the same
     * open file the bytes are read from. The stream is not buffered: read it in chunks. A failure while
     * reading is reported as {@link StorageFailure#READ_FAILED}, never as something about the content.
     * The checksum is not re-verified here; transfer verifies it.
     *
     * @throws StorageException {@link StorageFailure#OBJECT_NOT_FOUND} if no regular file exists for the
     *     reference; {@link StorageFailure#OBJECT_KEY_REJECTED} for a temporary object, another
     *     provider, or a path through or to a symbolic link
     */
    @Override
    public StorageReadResult open(StorageReadRequest request) throws IOException {
        Objects.requireNonNull(request, "request");
        StorageReference reference = request.reference();
        Path path = paths.resolveExisting(reference);
        String key = reference.objectKey();
        if (key.endsWith(PART_SUFFIX)) {
            throw new StorageException(StorageFailure.OBJECT_KEY_REJECTED, "temporary objects cannot be opened");
        }
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw notFound(null);
        }

        FileChannel channel;
        try {
            channel = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException e) {
            throw notFound(e);
        }
        // Until the result is returned, this method owns the channel and must close it on failure.
        try {
            long sizeBytes = channel.size();
            String filename = key.substring(key.lastIndexOf('/') + 1);
            return new StorageReadResult(new ReadFailureStream(Channels.newInputStream(channel)), sizeBytes, filename);
        } catch (Throwable failure) {
            try {
                channel.close();
            } catch (IOException e) {
                failure.addSuppressed(e);
            }
            throw failure;
        }
    }

    private static StorageException notFound(Throwable cause) {
        return new StorageException(StorageFailure.OBJECT_NOT_FOUND, "no object exists for this reference", cause);
    }

    @Override
    public VerifiedTransferResult transfer(VerifiedTransferRequest request) {
        throw new UnsupportedOperationException("transfer is not implemented yet (#18)");
    }

    @Override
    public QuarantineResult quarantine(QuarantineRequest request) {
        throw new UnsupportedOperationException("quarantine is not implemented yet (#18)");
    }

    @Override
    public CleanupResult cleanupStaging(StagingCleanupRequest request) {
        throw new UnsupportedOperationException("cleanupStaging is not implemented yet (#19)");
    }

    @Override
    public CleanupResult removeQuarantinedObject(QuarantineRemovalRequest request) {
        throw new UnsupportedOperationException("removeQuarantinedObject is not implemented yet (#19)");
    }

    @Override
    public StorageInspection inspect(StorageInspectionRequest request) {
        throw new UnsupportedOperationException("inspect is not implemented yet (#19)");
    }
}
