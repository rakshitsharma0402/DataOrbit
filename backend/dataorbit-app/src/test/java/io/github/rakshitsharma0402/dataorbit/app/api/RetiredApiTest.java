package io.github.rakshitsharma0402.dataorbit.app.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;

import io.github.rakshitsharma0402.dataorbit.app.DataOrbitApplication;

/**
 * Starts the real application on a random port, bound as configured in application.yml: {@code /api/v1}
 * is retired (ADR-0011) and only {@code /api/v2} is served.
 */
@SpringBootTest(classes = DataOrbitApplication.class, webEnvironment = WebEnvironment.RANDOM_PORT)
// Close the application after this class: it holds the runtime ownership lock (ADR-0002), and a
// cached context would block every later start in this test JVM.
@DirtiesContext
class RetiredApiTest {

    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Autowired
    private BuildProperties buildProperties;

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            GET    | /api/v1
            GET    | /api/v1/version
            GET    | /api/v1/datasets
            GET    | /api/v1/datasets/00000000-0000-0000-0000-000000000001/download
            POST   | /api/v1/uploads/initialize
            PUT    | /api/v1/uploads/00000000-0000-0000-0000-000000000001/content
            POST   | /api/v1/datasets/00000000-0000-0000-0000-000000000001/execute
            DELETE | /api/v1/datasets/00000000-0000-0000-0000-000000000001
            """)
    void everyApiV1RequestIsGoneWithASafeProblem(String method, String path) throws Exception {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                        .method(method, method.equals("GET") || method.equals("DELETE")
                                ? HttpRequest.BodyPublishers.noBody()
                                : HttpRequest.BodyPublishers.ofString("id,name\n1,a\n"))
                        .header("Origin", "https://elsewhere.example")
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).as("%s %s", method, path).isEqualTo(410);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(response.body())
                .contains("\"code\":\"API_VERSION_RETIRED\"", "\"status\":410", "/api/v2")
                .doesNotContain("hot/", "staging/", System.getProperty("java.io.tmpdir"), "Exception");
        assertThat(response.headers().firstValue("X-Correlation-Id")).isPresent();
    }

    @Test
    void theV2VersionEndpointIsServed() throws Exception {
        HttpResponse<String> response = get("http://127.0.0.1:" + port + "/api/v2/version");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"name\":\"DataOrbit\"", "\"version\":\"" + buildProperties.getVersion() + "\"");
    }

    @Test
    void versionMatchesTheMavenProjectVersion() {
        assertThat(buildProperties.getVersion()).isNotBlank().doesNotContain("${");
    }

    @Test
    void serverIsNotReachableOnNonLoopbackAddresses() throws IOException {
        List<InetAddress> nonLoopback = NetworkInterface.networkInterfaces()
                .flatMap(NetworkInterface::inetAddresses)
                .filter(address -> !address.isLoopbackAddress() && !address.isLinkLocalAddress())
                .toList();
        assumeFalse(nonLoopback.isEmpty(), "this machine has no non-loopback address to test against");

        for (InetAddress address : nonLoopback) {
            assertThatThrownBy(() -> {
                try (Socket socket = new Socket()) {
                    socket.connect(new InetSocketAddress(address, port), 1_000);
                }
            }).as("connection to %s:%d should be refused", address.getHostAddress(), port)
                    .isInstanceOf(IOException.class);
        }
    }

    private HttpResponse<String> get(String url) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
