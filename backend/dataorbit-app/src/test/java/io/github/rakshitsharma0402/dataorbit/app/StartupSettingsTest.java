package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.context.ConfigurableApplicationContext;

import io.github.rakshitsharma0402.dataorbit.configuration.InvalidStartupSettingException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.storage.local.LocalStorageService;

/** Starts the full application with bad settings and checks that startup fails before serving. */
class StartupSettingsTest {

    @ParameterizedTest(name = "{0}={1} fails startup")
    @CsvSource(delimiter = '|', value = {
        "server.address            | 0.0.0.0",
        "server.address            | ''",
        "server.address            | localhost",
        "server.address            | 192.168.1.10",
        "dataorbit.frontend-origin | ''",
        "dataorbit.frontend-origin | http://example.com",
        "dataorbit.frontend-origin | http://localhost:5173/app",
        "dataorbit.storage.root    | ''",
        "dataorbit.storage.root    | relative/storage",
        "dataorbit.storage.root    | /dataorbit-storage-root-that-does-not-exist"
    })
    void invalidOrMissingSettingFailsStartup(String setting, String value) {
        assertThatThrownBy(() -> start(setting + "=" + value))
                .hasRootCauseInstanceOf(InvalidStartupSettingException.class)
                .rootCause()
                .satisfies(cause -> assertThat(((InvalidStartupSettingException) cause).setting())
                        .isEqualTo(setting));
    }

    @Test
    void defaultSettingsStartAndCanBeClosed() {
        try (ConfigurableApplicationContext context = start()) {
            assertThat(context.isActive()).isTrue();
        }
    }

    @Test
    void anInvalidStorageRootStopsStartupBeforeAnyMigration() throws Exception {
        try (TemporarySchema schema = TemporarySchema.create()) {
            String[] settings = Stream.concat(Stream.of(schema.flywaySettings()),
                    Stream.of("dataorbit.storage.root=/dataorbit-storage-root-that-does-not-exist")).toArray(String[]::new);

            assertThatThrownBy(() -> start(settings)).hasRootCauseInstanceOf(InvalidStartupSettingException.class);

            assertThat(schema.hasTable("flyway_schema_history")).isFalse();
        }
    }

    @Test
    void aValidStorageRootGivesOneLocalStorageServiceThatTouchesNothingAtStartup(@TempDir Path root)
            throws Exception {
        try (ConfigurableApplicationContext context = start("dataorbit.storage.root=" + root)) {
            StorageService storage = context.getBean(StorageService.class);

            assertThat(storage).isInstanceOf(LocalStorageService.class);
            assertThat(storage.inspect(new StorageInspectionRequest(UUID.randomUUID(), List.of())).objects()).isEmpty();
            assertThat(root).isEmptyDirectory();
        }
    }

    @Test
    void failureReportNamesTheSettingAndTheFix() {
        InvalidStartupSettingException cause =
                new InvalidStartupSettingException("server.address", "must be a loopback address");

        FailureAnalysis analysis = new InvalidStartupSettingFailureAnalyzer()
                .analyze(new IllegalStateException("context refresh failed", cause));

        assertThat(analysis).isNotNull();
        assertThat(analysis.getDescription())
                .isEqualTo("Invalid startup setting 'server.address': must be a loopback address");
        assertThat(analysis.getAction()).contains("Fix 'server.address'");
    }

    private static ConfigurableApplicationContext start(String... settings) {
        return TestApplication.start(settings);
    }
}
