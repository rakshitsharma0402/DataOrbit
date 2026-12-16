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

import io.github.rakshitsharma0402.dataorbit.configuration.ClassificationProperties;
import io.github.rakshitsharma0402.dataorbit.configuration.InvalidStartupSettingException;
import io.github.rakshitsharma0402.dataorbit.configuration.RetiredSettings;
import io.github.rakshitsharma0402.dataorbit.configuration.UploadProperties;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.storage.local.LocalStorageService;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.CsvValidationPolicy;

/** Starts the full application with bad settings and checks that startup fails before serving. */
class StartupSettingsTest {

    @ParameterizedTest(name = "{0}={1} fails startup")
    @CsvSource(delimiter = '|', value = {
        "server.address            | 0.0.0.0",
        "server.address            | ''",
        "server.address            | localhost",
        "server.address            | 192.168.1.10",
        "dataorbit.web.allowed-origin | ''",
        "dataorbit.web.allowed-origin | http://example.com",
        "dataorbit.web.allowed-origin | http://localhost:5173/app",
        "dataorbit.storage.root    | ''",
        "dataorbit.storage.root    | relative/storage",
        "dataorbit.storage.root    | /dataorbit-storage-root-that-does-not-exist",
        "dataorbit.ingestion.upload.max-bytes | ''",
        "dataorbit.ingestion.upload.max-bytes | 0",
        "dataorbit.formats.csv.max-field-utf16-code-units | 0",
        "dataorbit.formats.csv.max-field-utf16-code-units | 536866815",
        "dataorbit.formats.csv.max-record-bytes | -1",
        "dataorbit.formats.csv.max-columns | 0",
        "dataorbit.formats.csv.max-reported-issues | 0",
        "dataorbit.storage.classification.hot-max-bytes | -1",
        "dataorbit.storage.classification.warm-max-bytes | 10000000",
        "dataorbit.storage.classification.warm-max-bytes | ''"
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

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "dataorbit.upload.max-bytes                | 1000",
        "dataorbit.validation.max-columns          | 10",
        "dataorbit.classification.hot-max-bytes    | 5000000",
        "dataorbit.maintenance.enabled             | true",
        "dataorbit.frontend-origin                 | http://127.0.0.1:5173"
    })
    void aRetiredV1SettingStopsStartupBeforeAnyMigration(String setting, String value) throws Exception {
        try (TemporarySchema schema = TemporarySchema.create()) {
            String[] settings = Stream.concat(Stream.of(schema.flywaySettings()), Stream.of(setting + "=" + value))
                    .toArray(String[]::new);

            assertThatThrownBy(() -> start(settings))
                    .hasRootCauseInstanceOf(InvalidStartupSettingException.class)
                    .rootCause()
                    .satisfies(cause -> assertThat(((InvalidStartupSettingException) cause).setting()).isEqualTo(setting))
                    .hasMessageContaining("use " + RetiredSettings.RENAMED.get(setting));

            assertThat(schema.hasTable("flyway_schema_history")).isFalse();
        }
    }

    @Test
    void anInvalidPolicySettingStopsStartupBeforeAnyMigration() throws Exception {
        try (TemporarySchema schema = TemporarySchema.create()) {
            String[] settings = Stream.concat(Stream.of(schema.flywaySettings()),
                    Stream.of("dataorbit.storage.classification.warm-max-bytes=1")).toArray(String[]::new);

            assertThatThrownBy(() -> start(settings)).hasRootCauseInstanceOf(InvalidStartupSettingException.class);

            assertThat(schema.hasTable("flyway_schema_history")).isFalse();
        }
    }

    @Test
    void theDefaultsAreTheHandbookValues() {
        try (ConfigurableApplicationContext context = start()) {
            assertThat(context.getBean(UploadProperties.class).maxBytes()).isEqualTo(250_000_000L);
            assertThat(context.getBean(CsvValidationPolicy.class)).isEqualTo(CsvValidationPolicy.DEFAULTS);
            assertThat(context.getBean(ClassificationProperties.class))
                    .isEqualTo(new ClassificationProperties(10_000_000L, 100_000_000L));
        }
    }

    @Test
    void theCsvPolicyIsBuiltFromTheSettingsUpToTheParserCeiling() {
        try (ConfigurableApplicationContext context = start(
                "dataorbit.formats.csv.max-field-utf16-code-units=536866814",
                "dataorbit.formats.csv.max-record-bytes=20",
                "dataorbit.formats.csv.max-columns=3",
                "dataorbit.formats.csv.max-reported-issues=7")) {
            assertThat(context.getBean(CsvValidationPolicy.class))
                    .isEqualTo(new CsvValidationPolicy(536_866_814L, 20, 3, 7));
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

    @Test
    void theTlsProxyNeedsForwardedHeaders() {
        assertThatThrownBy(() -> start("dataorbit.web.tls-proxy=true", "server.address=0.0.0.0",
                "dataorbit.web.allowed-origin=https://dataorbit.test"))
                .hasRootCauseInstanceOf(InvalidStartupSettingException.class)
                .rootCause()
                .satisfies(cause -> assertThat(((InvalidStartupSettingException) cause).setting())
                        .isEqualTo("server.forward-headers-strategy"));
    }

    @Test
    void behindTheTlsProxyTheBackendBindsEveryInterfaceAndAcceptsOnlyThePublicOrigin() throws Exception {
        try (ConfigurableApplicationContext context = start("dataorbit.web.tls-proxy=true",
                "server.forward-headers-strategy=native", "server.address=0.0.0.0",
                "dataorbit.web.allowed-origin=https://dataorbit.test")) {
            String port = context.getEnvironment().getRequiredProperty("local.server.port");
            java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();
            java.net.URI session = java.net.URI.create("http://127.0.0.1:" + port + "/api/v2/session");
            String body = "{\"username\":\"nobody\",\"password\":\"wrong-password\"}";
            java.net.http.HttpResponse<String> publicOrigin = client.send(java.net.http.HttpRequest.newBuilder(session)
                    .header("Origin", "https://dataorbit.test").header("X-Forwarded-Proto", "https")
                    .header("Content-Type", "application/json")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body)).build(),
                    java.net.http.HttpResponse.BodyHandlers.ofString());
            java.net.http.HttpResponse<String> otherOrigin = client.send(java.net.http.HttpRequest.newBuilder(session)
                    .header("Origin", "http://127.0.0.1:5173").header("Content-Type", "application/json")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body)).build(),
                    java.net.http.HttpResponse.BodyHandlers.ofString());
            // The public origin reaches the sign-in check; any other origin is refused before it.
            assertThat(publicOrigin.statusCode()).as(publicOrigin.body()).isNotEqualTo(403);
            assertThat(otherOrigin.statusCode()).isEqualTo(403);
        }
    }

    private static ConfigurableApplicationContext start(String... settings) {
        return TestApplication.start(settings);
    }
}
