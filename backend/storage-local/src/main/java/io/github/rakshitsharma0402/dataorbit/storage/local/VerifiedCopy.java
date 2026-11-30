package io.github.rakshitsharma0402.dataorbit.storage.local;

import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.local.LocalFiles.Measured;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.WritableByteChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Objects;

/**
 * The verified-copy protocol shared by transfer and quarantine (handbook chapter 10): source →
 * destination temporary file → size and SHA-256 verification → safe finalization. The source is only
 * ever read. Neither this class nor its callers touch PostgreSQL.
 */
final class VerifiedCopy {

    /** A finalized, verified destination. */
    record Verified(StorageReference destination, long sizeBytes, String sha256) {}

    private final ObjectPaths paths;
    private final CopyFaults faults;

    VerifiedCopy(ObjectPaths paths, CopyFaults faults) {
        this.paths = Objects.requireNonNull(paths, "paths");
        this.faults = Objects.requireNonNull(faults, "faults");
    }

    /**
     * Copies {@code source} to {@code destination} and verifies the result.
     *
     * <ol>
     *   <li>If a finalized destination already exists, it is re-read: identical size and SHA-256 make
     *       it the verified result (a retry after a crash following a verified copy); anything else is
     *       {@link StorageFailure#OBJECT_ALREADY_EXISTS}, left untouched.
     *   <li>The bytes are copied into {@code destination.part} (created new), hashing the source as it
     *       is read, then forced to disk and closed.
     *   <li>A source whose SHA-256 differs from {@code expectedSha256} is {@link
     *       StorageFailure#CHECKSUM_MISMATCH}: the staged bytes themselves are not what was recorded.
     *   <li>The temporary copy is re-read from disk; a different size or SHA-256 is {@link
     *       StorageFailure#CHECKSUM_MISMATCH}.
     *   <li>The temporary copy is renamed atomically to the destination, never overwriting.
     * </ol>
     *
     * <p>On any failure, only the {@code .part} file this call created is removed.
     *
     * @param source a resolved, existing regular file; never modified
     * @param destination the finalized object to create
     * @param expectedSha256 the checksum recorded when the source was staged
     */
    Verified copy(Path source, StorageReference destination, String expectedSha256) throws IOException {
        Path part = paths.resolveForWrite(ObjectPaths.reference(destination.objectKey() + LocalFiles.PART_SUFFIX));
        Path target = paths.resolveExisting(destination);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            return existing(source, target, destination, expectedSha256);
        }

        FileChannel out;
        try {
            out = FileChannel.open(
                    part, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        } catch (FileAlreadyExistsException e) {
            throw new StorageException(
                    StorageFailure.OBJECT_ALREADY_EXISTS, "an interrupted copy of this object already exists", e);
        }

        // From here on, the .part file exists because this call created it, so it is safe to remove.
        try {
            MessageDigest sourceDigest = LocalFiles.sha256();
            long sizeBytes;
            try (out;
                    FileChannel in = openSource(source)) {
                sizeBytes = copy(in, faults.wrapDestination(out), sourceDigest);
                out.force(true);
            }
            if (!LocalFiles.hex(sourceDigest).equals(expectedSha256)) {
                throw mismatch("source does not match its expected checksum");
            }

            faults.beforeVerify(part);
            Measured copied = LocalFiles.measure(part);
            if (copied.sizeBytes() != sizeBytes || !copied.sha256().equals(expectedSha256)) {
                throw mismatch("copy does not match the expected checksum");
            }

            LocalFiles.requireAbsent(target, "an object already exists at the destination");
            Files.move(part, target, StandardCopyOption.ATOMIC_MOVE);
            return new Verified(destination, sizeBytes, expectedSha256);
        } catch (Throwable failure) {
            LocalFiles.removeOwnTemporary(part, failure);
            throw failure;
        }
    }

    private static Verified existing(Path source, Path target, StorageReference destination, String expectedSha256)
            throws IOException {
        if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
            Measured found = LocalFiles.measure(target);
            if (found.sha256().equals(expectedSha256) && found.sizeBytes() == Files.size(source)) {
                return new Verified(destination, found.sizeBytes(), found.sha256());
            }
        }
        throw new StorageException(
                StorageFailure.OBJECT_ALREADY_EXISTS, "a different object already exists at the destination");
    }

    private static FileChannel openSource(Path source) throws IOException {
        try {
            return FileChannel.open(source, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException e) {
            throw new StorageException(StorageFailure.OBJECT_NOT_FOUND, "no object exists for the source reference", e);
        }
    }

    private static long copy(FileChannel in, WritableByteChannel out, MessageDigest digest) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(LocalFiles.BUFFER_BYTES);
        long total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            digest.update(buffer.array(), 0, read);
            total += read;
            buffer.flip();
            while (buffer.hasRemaining()) {
                out.write(buffer);
            }
            buffer.clear();
        }
        return total;
    }

    private static StorageException mismatch(String message) {
        return new StorageException(StorageFailure.CHECKSUM_MISMATCH, message);
    }
}
