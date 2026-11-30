package io.github.rakshitsharma0402.dataorbit.storage.local;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ObjectPathsTest {

    @TempDir
    Path temp;

    private Path rootDir;
    private Path outside;
    private ObjectPaths paths;

    @BeforeEach
    void setUp() throws IOException {
        rootDir = Files.createDirectory(temp.resolve("root"));
        outside = Files.createDirectory(temp.resolve("outside"));
        paths = new ObjectPaths(rootDir);
    }

    @Test
    void resolvesBeneathTheRootAndCreatesParentsForWriting() throws IOException {
        Path target = paths.resolveForWrite(ObjectPaths.reference("staging/d1/a1.csv"));

        assertThat(target).isEqualTo(paths.root().resolve("staging").resolve("d1").resolve("a1.csv"));
        assertThat(target.getParent()).isDirectory();
        assertThat(target).doesNotExist();
    }

    @Test
    void resolvingAnExistingObjectCreatesNothing() throws IOException {
        Path target = paths.resolveExisting(ObjectPaths.reference("hot/d1.csv"));

        assertThat(target).isEqualTo(paths.root().resolve("hot").resolve("d1.csv"));
        assertThat(paths.root().resolve("hot")).doesNotExist();
    }

    @Test
    void rejectsAnotherProvider() {
        assertRejected(
                () -> paths.resolveForWrite(new StorageReference("s3", "staging/d1/a1.csv")),
                "reference belongs to another storage provider");
    }

    @Test
    void rejectsADirectorySymlinkThatLeavesTheRoot() throws IOException {
        Files.createSymbolicLink(paths.root().resolve("staging"), outside);

        assertRejected(
                () -> paths.resolveForWrite(ObjectPaths.reference("staging/d1/a1.csv")),
                "object key resolves through a symbolic link");
        assertRejected(
                () -> paths.resolveExisting(ObjectPaths.reference("staging/d1/a1.csv")),
                "object key resolves through a symbolic link");
        assertThat(outside).isEmptyDirectory();
    }

    @Test
    void rejectsANestedDirectorySymlinkEvenWhenItPointsInsideTheRoot() throws IOException {
        Path staging = Files.createDirectory(paths.root().resolve("staging"));
        Path hot = Files.createDirectory(paths.root().resolve("hot"));
        Files.createSymbolicLink(staging.resolve("d1"), hot);

        assertRejected(
                () -> paths.resolveForWrite(ObjectPaths.reference("staging/d1/a1.csv")),
                "object key resolves through a symbolic link");
        assertThat(hot).isEmptyDirectory();
    }

    @Test
    void rejectsAFileWhereADirectoryIsExpected() throws IOException {
        Files.writeString(paths.root().resolve("staging"), "not a directory");

        assertRejected(
                () -> paths.resolveForWrite(ObjectPaths.reference("staging/d1/a1.csv")),
                "object key passes through something that is not a directory");
    }

    @Test
    void rejectsAnExistingObjectThatIsASymlink() throws IOException {
        Path secret = Files.writeString(outside.resolve("secret.csv"), "secret");
        Files.createDirectory(paths.root().resolve("hot"));
        Files.createSymbolicLink(paths.root().resolve("hot").resolve("d1.csv"), secret);

        assertRejected(
                () -> paths.resolveExisting(ObjectPaths.reference("hot/d1.csv")),
                "object key resolves to a symbolic link");
    }

    @Test
    void acceptsARootReachedThroughASymlink() throws IOException {
        Path link = Files.createSymbolicLink(temp.resolve("root-link"), rootDir);

        assertThat(new ObjectPaths(link).root()).isEqualTo(rootDir.toRealPath());
    }

    @Test
    void rejectsARelativeMissingOrNonDirectoryRoot() throws IOException {
        Path file = Files.writeString(temp.resolve("file"), "x");

        assertThatThrownBy(() -> new ObjectPaths(Path.of("relative/root")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("storage root must be an absolute path");
        assertThatThrownBy(() -> new ObjectPaths(temp.resolve("missing")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("storage root must be an existing directory");
        assertThatThrownBy(() -> new ObjectPaths(file))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("storage root must be an existing directory");
    }

    @Test
    void rejectionMessagesNeverContainLocalPaths() throws IOException {
        Files.createSymbolicLink(paths.root().resolve("staging"), outside);

        assertThatThrownBy(() -> paths.resolveForWrite(ObjectPaths.reference("staging/d1/a1.csv")))
                .message()
                .doesNotContain(temp.toString())
                .doesNotContain(paths.root().toString());
    }

    private static void assertRejected(ThrowingCallable call, String message) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        StorageException.class, e -> assertThat(e.failure()).isEqualTo(StorageFailure.OBJECT_KEY_REJECTED))
                .hasMessage(message);
    }
}
