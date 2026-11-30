package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;

/** API-01: the upload endpoints' status codes and the stable error envelope (decisions BF, BG). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class UploadApiContractTest {

    private UploadApi api;

    @BeforeAll
    void start() throws Exception {
        api = UploadApi.start("dataorbit.upload.max-bytes=1000");
    }

    @AfterAll
    void stop() throws Exception {
        api.close();
    }

    @Test
    void initializeReturns201WithTheNewDataset() throws Exception {
        HttpResponse<String> response = api.initialize("{\"originalFilename\":\"sales.csv\",\"declaredSizeBytes\":1000}");

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(t -> assertThat(t).startsWith("application/json"));
        UUID id = UploadApi.datasetId(response.body());
        assertThat(response.body()).isEqualTo("{\"datasetId\":\"" + id + "\"}");
        assertThat(api.app.getBean(UploadCommands.class).find(id)).isPresent();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "not json",
        "{}",
        "{\"originalFilename\":\"a.csv\"}",
        "{\"declaredSizeBytes\":1}",
        "{\"originalFilename\":\"a.csv\",\"declaredSizeBytes\":-1}",
        "{\"originalFilename\":\"a\\nb.csv\",\"declaredSizeBytes\":1}",
        "{\"originalFilename\":\"a.csv\",\"declaredSizeBytes\":\"lots\"}"
    })
    void aMalformedInitializeIs400(String body) throws Exception {
        assertError(api.initialize(body), 400, "INVALID_REQUEST", null);
    }

    @Test
    void aDeclaredSizeOverTheMaximumIs413AndCreatesNothing() throws Exception {
        long before = datasetCount();

        assertError(api.initialize("{\"originalFilename\":\"a.csv\",\"declaredSizeBytes\":1001}"), 413, "UPLOAD_TOO_LARGE", null);
        assertThat(datasetCount()).isEqualTo(before);
    }

    @Test
    void aPutForAnUnknownDatasetIs404() throws Exception {
        UUID unknown = UUID.randomUUID();

        assertError(api.put(unknown, "a\n1\n".getBytes()), 404, "DATASET_NOT_FOUND", unknown);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"not-a-uuid", "123", "0B7E3C1E6A8F4C2E9D550F2A4A3F9B10"})
    void aPutWithAnInvalidIdIs400(String id) throws Exception {
        assertError(api.put(id, "text/csv", HttpRequest.BodyPublishers.ofString("a\n")), 400, "INVALID_REQUEST", null);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"text/plain", "application/json", "application/octet-stream", "multipart/form-data; boundary=x", "nonsense"})
    void aPutThatIsNotCsvIs415AndClaimsNothing(String type) throws Exception {
        UUID id = api.initialize("a.csv", 2);

        assertError(api.put(id.toString(), type, HttpRequest.BodyPublishers.ofString("a\n")), 415, "UNSUPPORTED_MEDIA_TYPE", null);
        assertThat(api.app.getBean(UploadCommands.class).find(id).orElseThrow().attemptId()).isNull();
    }

    @Test
    void aPutWithoutAContentTypeIs415() throws Exception {
        UUID id = api.initialize("a.csv", 2);

        assertError(api.put(id.toString(), null, HttpRequest.BodyPublishers.ofString("a\n")), 415, "UNSUPPORTED_MEDIA_TYPE", null);
    }

    @Test
    void csvWithACharsetParameterIsAccepted() throws Exception {
        UUID id = api.initialize("a.csv", 4);

        HttpResponse<String> response =
                api.put(id.toString(), "text/csv; charset=utf-8", HttpRequest.BodyPublishers.ofString("a\n1\n"));

        assertThat(response.statusCode()).isEqualTo(200);
    }

    private long datasetCount() {
        return api.app.getBean(org.springframework.jdbc.core.simple.JdbcClient.class)
                .sql("SELECT count(*) FROM datasets").query(Long.class).single();
    }

    private void assertError(HttpResponse<String> response, int status, String code, UUID datasetId) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(t -> assertThat(t).startsWith("application/json"));
        assertThat(response.body())
                .startsWith("{\"code\":\"" + code + "\",\"message\":\"")
                .doesNotContain(api.root.toString(), "Exception", "at io.", "jdbc:");
        if (datasetId == null) {
            assertThat(response.body()).doesNotContain("datasetId");
        } else {
            assertThat(response.body()).endsWith(",\"datasetId\":\"" + datasetId + "\"}");
        }
    }
}
