package io.github.rakshitsharma0402.dataorbit.app;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.context.ConfigurableApplicationContext;

/**
 * A running DataOrbit on its own temporary schema and temporary storage root, with an HTTP client.
 * Closing it stops the application, drops the schema and deletes the root.
 */
final class UploadApi implements AutoCloseable {

    private static final Pattern DATASET_ID = Pattern.compile("\"datasetId\":\"([0-9a-f-]{36})\"");

    final TemporarySchema schema;
    final Path root;
    ConfigurableApplicationContext app;
    // HTTP/1.1 as the backend serves it; the JDK default would first try an h2c upgrade.
    final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private int port;
    private String base;

    private UploadApi(TemporarySchema schema, Path root, ConfigurableApplicationContext app) {
        this.schema = schema;
        this.root = root;
        this.app = app;
        this.port = Integer.parseInt(app.getEnvironment().getRequiredProperty("local.server.port"));
        this.base = "http://127.0.0.1:" + port;
    }

    /**
     * Closes the application and starts a new one on the same schema and storage root: a restart
     * with a new run ID, as after a crash once the old process is gone.
     */
    void restart(String... settings) {
        app.close();
        List<String> all = new ArrayList<>(List.of(schema.flywaySettings()));
        all.add("dataorbit.storage.root=" + root);
        all.addAll(List.of(settings));
        app = TestApplication.start(all.toArray(String[]::new));
        port = Integer.parseInt(app.getEnvironment().getRequiredProperty("local.server.port"));
        base = "http://127.0.0.1:" + port;
    }

    HttpResponse<String> post(String path) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create(base + path))
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    int port() {
        return port;
    }

    static UploadApi start(String... settings) throws SQLException, IOException {
        TemporarySchema schema = TemporarySchema.create();
        Path root = Files.createTempDirectory("dataorbit-upload-test").toRealPath();
        List<String> all = new ArrayList<>(List.of(schema.flywaySettings()));
        all.add("dataorbit.storage.root=" + root);
        all.addAll(List.of(settings));
        try {
            return new UploadApi(schema, root, TestApplication.start(all.toArray(String[]::new)));
        } catch (RuntimeException e) {
            schema.close();
            throw e;
        }
    }

    HttpResponse<String> initialize(String json) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create(base + "/api/v1/uploads/initialize"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    UUID initialize(String filename, long declared) throws IOException, InterruptedException {
        HttpResponse<String> response =
                initialize("{\"originalFilename\":\"" + filename + "\",\"declaredSizeBytes\":" + declared + "}");
        if (response.statusCode() != 201) {
            throw new IllegalStateException("initialize returned " + response.statusCode() + ": " + response.body());
        }
        return datasetId(response.body());
    }

    HttpResponse<String> put(String datasetId, String contentType, HttpRequest.BodyPublisher body)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + "/api/v1/uploads/" + datasetId + "/content"))
                .PUT(body);
        if (contentType != null) {
            request.header("Content-Type", contentType);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> put(UUID datasetId, byte[] csv) throws IOException, InterruptedException {
        return put(datasetId.toString(), "text/csv", HttpRequest.BodyPublishers.ofByteArray(csv));
    }

    HttpResponse<String> execute(String datasetId) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create(base + "/api/v1/datasets/" + datasetId + "/execute"))
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create(base + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<byte[]> getBytes(String path) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create(base + path)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
    }

    /** Initializes and uploads the bytes; returns the STAGED dataset. */
    UUID staged(String filename, byte[] csv) throws IOException, InterruptedException {
        UUID id = initialize(filename, csv.length);
        HttpResponse<String> response = put(id, csv);
        if (response.statusCode() != 200) {
            throw new IllegalStateException("upload returned " + response.statusCode() + ": " + response.body());
        }
        return id;
    }

    static UUID datasetId(String json) {
        Matcher matcher = DATASET_ID.matcher(json);
        if (!matcher.find()) {
            throw new IllegalStateException("no datasetId in " + json);
        }
        return UUID.fromString(matcher.group(1));
    }

    @Override
    public void close() throws Exception {
        try {
            app.close();
        } finally {
            schema.close();
            try (var files = Files.walk(root)) {
                for (Path path : files.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }
}
