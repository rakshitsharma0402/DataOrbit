package io.github.rakshitsharma0402.dataorbit.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StoragePropertiesTest {

    @TempDir
    Path temp;

    @Test
    void acceptsAnExistingWritableDirectory() {
        StorageProperties properties = new StorageProperties(temp.toString());

        assertThat(properties.rootPath()).isEqualTo(temp);
    }

    @Test
    void acceptsARootReachedThroughASymlink() throws IOException {
        Path real = Files.createDirectory(temp.resolve("real"));
        Path link = Files.createSymbolicLink(temp.resolve("link"), real);

        assertThat(new StorageProperties(link.toString()).rootPath()).isEqualTo(link);
    }

    @ParameterizedTest(name = "''{0}''")
    @ValueSource(strings = {"", "  ", "${DATAORBIT_STORAGE_ROOT}"})
    void rejectsAMissingRoot(String root) {
        assertRejected(root, "is required; set the DATAORBIT_STORAGE_ROOT environment variable");
        assertRejected(null, "is required");
    }

    @Test
    void rejectsARelativeOrTildePath() {
        assertRejected("data/storage", "must be an absolute path");
        assertRejected("~/dataorbit-storage", "must be an absolute path; ~ is not expanded");
        assertRejected("bad\u0000path", "must be a valid path");
    }

    @Test
    void rejectsAMissingDirectoryWithoutCreatingIt() {
        Path missing = temp.resolve("not-there");

        assertRejected(missing.toString(), "must be an existing directory; DataOrbit never creates it");
        assertThat(missing).doesNotExist();
    }

    @Test
    void rejectsARegularFile() throws IOException {
        Path file = Files.writeString(temp.resolve("file.txt"), "x");

        assertRejected(file.toString(), "must be a directory");
    }

    @Test
    void rejectsADirectoryThisProcessCannotWrite() throws IOException {
        assumeFalse("root".equals(System.getProperty("user.name")), "root can write without permission");
        Path locked = Files.createDirectory(temp.resolve("locked"));
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("r-x------"));
        try {
            assertRejected(locked.toString(), "must be readable, writable and searchable by DataOrbit");
        } finally {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwx------"));
        }
    }

    private void assertRejected(String root, String problem) {
        assertThatThrownBy(() -> new StorageProperties(root))
                .isInstanceOfSatisfying(InvalidStartupSettingException.class,
                        e -> assertThat(e.setting()).isEqualTo("dataorbit.storage.root"))
                .hasMessageContaining("'dataorbit.storage.root'")
                .hasMessageContaining(problem)
                .hasMessageNotContaining(temp.toString());
    }
}
