package io.github.rakshitsharma0402.dataorbit.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class V1BackupSetTest {

    private static final V1BackupSet.LiveFacts LIVE = new V1BackupSet.LiveFacts("3", "QUARANTINED=1 STORED=4", 9);

    @TempDir
    Path dir;

    @Test
    void aMatchingSetIsAccepted() throws Exception {
        write("3", "QUARANTINED=1 STORED=4", "9");
        assertThatCode(() -> V1BackupSet.verify(dir.toString(), LIVE)).doesNotThrowAnyException();
    }

    @Test
    void aMissingSettingIsRefusedWithItsName() {
        for (String setting : new String[] {null, " "}) {
            assertThatThrownBy(() -> V1BackupSet.verify(setting, LIVE))
                    .isInstanceOfSatisfying(InvalidStartupSettingException.class,
                            e -> assertThat(e.setting()).isEqualTo(V1BackupSet.SETTING))
                    .hasMessageContaining("scripts/backup.sh");
        }
        assertThatThrownBy(() -> V1BackupSet.verify("relative/dir", LIVE)).hasMessageContaining("absolute path");
    }

    @Test
    void everyManifestFactMustMatch() throws Exception {
        write("2", "QUARANTINED=1 STORED=4", "9");
        assertThatThrownBy(() -> V1BackupSet.verify(dir.toString(), LIVE)).hasMessageContaining("flyway_version differs");
        write("3", "STORED=4", "9");
        assertThatThrownBy(() -> V1BackupSet.verify(dir.toString(), LIVE)).hasMessageContaining("datasets_by_disposition differs");
        write("3", "QUARANTINED=1 STORED=4", "8");
        assertThatThrownBy(() -> V1BackupSet.verify(dir.toString(), LIVE)).hasMessageContaining("files_in_storage_root differs");
    }

    @Test
    void checksumsMustListAndMatchEveryFile() throws Exception {
        write("3", "QUARANTINED=1 STORED=4", "9");
        Files.writeString(dir.resolve("database.dump"), "other");
        assertThatThrownBy(() -> V1BackupSet.verify(dir.toString(), LIVE))
                .hasMessageContaining("database.dump of the backup set does not match")
                .hasMessageNotContaining(dir.toString());

        write("3", "QUARANTINED=1 STORED=4", "9");
        Files.writeString(dir.resolve("SHA256SUMS"), Files.readAllLines(dir.resolve("SHA256SUMS")).get(0) + "\n");
        assertThatThrownBy(() -> V1BackupSet.verify(dir.toString(), LIVE)).hasMessageContaining("does not list storage.tar");
    }

    @Test
    void countsRegularFilesWithoutFollowingLinks() throws Exception {
        Path root = Files.createDirectory(dir.resolve("root"));
        Files.createDirectories(root.resolve("hot/a"));
        Files.writeString(root.resolve("hot/a/a.csv"), "x");
        Files.writeString(root.resolve("top.txt"), "y");
        Files.createSymbolicLink(root.resolve("link"), root.resolve("top.txt"));
        assertThat(V1BackupSet.countFiles(root)).isEqualTo(2);
    }

    private void write(String version, String datasets, String files) throws Exception {
        Files.writeString(dir.resolve("database.dump"), "dump");
        Files.writeString(dir.resolve("storage.tar"), "tar");
        Files.writeString(dir.resolve("manifest.txt"), "DataOrbit backup\nflyway_version: " + version
                + "\ndatasets_by_disposition: " + datasets + "\nfiles_in_storage_root: " + files + "\n");
        StringBuilder sums = new StringBuilder();
        for (String file : List.of("database.dump", "storage.tar", "manifest.txt")) {
            sums.append(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(Files.readAllBytes(dir.resolve(file))))).append("  ").append(file).append('\n');
        }
        Files.writeString(dir.resolve("SHA256SUMS"), sums);
    }
}
