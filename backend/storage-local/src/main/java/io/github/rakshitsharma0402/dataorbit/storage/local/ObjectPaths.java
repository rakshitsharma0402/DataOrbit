package io.github.rakshitsharma0402.dataorbit.storage.local;

import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Objects;

/**
 * The only place in DataOrbit where an object key becomes a filesystem path (handbook chapters 10
 * and 17).
 *
 * <p>A key is resolved one segment at a time beneath the storage root. Every directory on the way
 * must be a real directory, not a symbolic link, so a link planted inside the root cannot redirect a
 * read or write outside it. The {@link StorageReference} constructor has already rejected {@code ..},
 * absolute keys and backslashes; this class re-checks containment anyway.
 *
 * <p>Between this check and the following file operation, the tree could in principle change. V1
 * accepts that window: exactly one backend owns the storage root (ADR-0002), and nothing else is
 * meant to write there.
 */
final class ObjectPaths {

    /** The provider name this adapter accepts and writes into its references. */
    static final String PROVIDER = "local";

    private static final LinkOption[] NO_FOLLOW = {LinkOption.NOFOLLOW_LINKS};

    private final Path root;

    /**
     * @param root the storage root: an absolute path to an existing directory. The root itself may be
     *     reached through a symbolic link (for example {@code /tmp} on macOS); it is resolved once here.
     * @throws IllegalArgumentException if the root is relative or not an existing directory
     * @throws IOException if the root cannot be resolved
     */
    ObjectPaths(Path root) throws IOException {
        Objects.requireNonNull(root, "root");
        if (!root.isAbsolute()) {
            throw new IllegalArgumentException("storage root must be an absolute path");
        }
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("storage root must be an existing directory");
        }
        this.root = root.toRealPath();
    }

    /** The resolved storage root. */
    Path root() {
        return root;
    }

    /** Creates a reference to {@code key} for this provider. */
    static StorageReference reference(String key) {
        return new StorageReference(PROVIDER, key);
    }

    /**
     * Resolves a reference for writing a new object, creating missing parent directories.
     *
     * @throws StorageException with {@link StorageFailure#OBJECT_KEY_REJECTED} if the reference
     *     belongs to another provider or resolves through a symbolic link or a non-directory
     */
    Path resolveForWrite(StorageReference reference) throws IOException {
        return resolve(reference, true);
    }

    /**
     * Resolves a reference to an object that may already exist, without creating anything. A missing
     * parent directory is not an error: the returned path then simply does not exist.
     *
     * @throws StorageException with {@link StorageFailure#OBJECT_KEY_REJECTED} as for {@link
     *     #resolveForWrite}, or if the object itself is a symbolic link
     */
    Path resolveExisting(StorageReference reference) throws IOException {
        Path target = resolve(reference, false);
        if (Files.isSymbolicLink(target)) {
            throw rejected("object key resolves to a symbolic link");
        }
        return target;
    }

    /**
     * Resolves a reference for inspection only: like {@link #resolveExisting}, but the object itself
     * may be a symbolic link, which the caller reports without following.
     *
     * @throws StorageException with {@link StorageFailure#OBJECT_KEY_REJECTED} if the reference belongs
     *     to another provider or a directory on the way is a symbolic link or not a directory
     */
    Path resolveForInspection(StorageReference reference) throws IOException {
        return resolve(reference, false);
    }

    private Path resolve(StorageReference reference, boolean createParents) throws IOException {
        Objects.requireNonNull(reference, "reference");
        if (!PROVIDER.equals(reference.provider())) {
            throw rejected("reference belongs to another storage provider");
        }
        String[] segments = reference.objectKey().split("/");
        Path current = root;
        boolean parentsExist = true;
        for (int i = 0; i < segments.length - 1; i++) {
            current = child(current, segments[i]);
            if (parentsExist) {
                parentsExist = checkOrCreateDirectory(current, createParents);
            }
        }
        Path target = child(current, segments[segments.length - 1]);
        if (!target.normalize().startsWith(root) || target.getNameCount() != root.getNameCount() + segments.length) {
            throw rejected("object key does not stay beneath the storage root");
        }
        return target;
    }

    /** Resolves one key segment and checks that it names exactly one child of {@code parent}. */
    private static Path child(Path parent, String segment) throws StorageException {
        Path child = parent.resolve(segment);
        if (!parent.equals(child.getParent())) {
            throw rejected("object key segment is not a single file name");
        }
        return child;
    }

    /** Returns whether the directory exists afterwards. */
    private static boolean checkOrCreateDirectory(Path dir, boolean create) throws IOException {
        if (!Files.exists(dir, NO_FOLLOW)) {
            if (!create) {
                return false;
            }
            try {
                Files.createDirectory(dir);
                return true;
            } catch (FileAlreadyExistsException e) {
                // Created concurrently; fall through and check what is there now.
            }
        }
        if (Files.isSymbolicLink(dir)) {
            throw rejected("object key resolves through a symbolic link");
        }
        if (!Files.isDirectory(dir, NO_FOLLOW)) {
            throw rejected("object key passes through something that is not a directory");
        }
        return true;
    }

    private static StorageException rejected(String message) {
        return new StorageException(StorageFailure.OBJECT_KEY_REJECTED, message);
    }
}
