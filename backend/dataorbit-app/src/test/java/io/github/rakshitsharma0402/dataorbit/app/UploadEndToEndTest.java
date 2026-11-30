package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.Statement;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

import io.github.rakshitsharma0402.dataorbit.status.DatasetUpload;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;
import io.github.rakshitsharma0402.dataorbit.status.UploadState;

/**
 * Milestone 4 acceptance evidence: API-driven uploads with the correct database rows, SHA-256
 * metadata and deterministic 409/413 behaviour, against real PostgreSQL and a real storage root.
 */
class UploadEndToEndTest {

    private static final byte[] CSV = "id,name,amount\n1,Ada,12.50\n2,Grace,7.25\n".getBytes(StandardCharsets.UTF_8);

    @Test
    void aFullUploadIsStagedWithItsChecksumAndRecorded() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.initialize("Sales Q4.csv", CSV.length);

            HttpResponse<String> response = api.put(id, CSV);

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo("{\"datasetId\":\"" + id + "\",\"safeFilename\":\"Sales Q4.csv\","
                    + "\"sizeBytes\":" + CSV.length + ",\"sha256Checksum\":\"" + sha256(CSV) + "\"}");
            DatasetUpload row = row(api, id);
            assertThat(row.state()).isEqualTo(UploadState.STAGED);
            assertThat(row.staged().sizeBytes()).isEqualTo(CSV.length);
            assertThat(row.staged().sha256()).isEqualTo(sha256(CSV));
            assertThat(row.staged().location().objectKey()).isEqualTo("staging/" + id + "/" + row.attemptId() + ".csv");
            assertThat(Files.readAllBytes(stagedFile(api, row))).isEqualTo(CSV);
            assertThat(events(api, id)).containsExactly("DATASET_INITIALIZED", "UPLOAD_CLAIMED", "UPLOAD_STAGED");
        }
    }

    @Test
    void a50MbUploadIsStreamedAndVerified() throws Exception {
        long size = 50_000_000;
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.initialize("big.csv", size);

            HttpResponse<String> response = api.put(id.toString(), "text/csv",
                    HttpRequest.BodyPublishers.ofInputStream(() -> generated(size)));

            assertThat(response.statusCode()).isEqualTo(200);
            DatasetUpload row = row(api, id);
            assertThat(row.staged().sizeBytes()).isEqualTo(size);
            assertThat(row.staged().sha256()).isEqualTo(sha256(generated(size)));
            assertThat(Files.size(stagedFile(api, row))).isEqualTo(size);
        }
    }

    @Test
    void aSecondPutAfterStagedIs409AndLeavesTheStagedBytes() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.initialize("a.csv", CSV.length);
            assertThat(api.put(id, CSV).statusCode()).isEqualTo(200);
            DatasetUpload staged = row(api, id);

            HttpResponse<String> again = api.put(id, "x,y\n9,9\n".getBytes(StandardCharsets.UTF_8));

            assertThat(again.statusCode()).isEqualTo(409);
            assertThat(again.body()).contains("\"code\":\"UPLOAD_CONFLICT\"");
            assertThat(row(api, id)).isEqualTo(staged);
            assertThat(Files.readAllBytes(stagedFile(api, staged))).isEqualTo(CSV);
            assertThat(stagingFiles(api, id)).hasSize(1);
        }
    }

    @Test
    void upl01_aConcurrentPutWhileTheFirstIsStreamingIs409() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.initialize("a.csv", 2 * CSV.length);
            CountDownLatch release = new CountDownLatch(1);
            CompletableFuture<HttpResponse<String>> first = CompletableFuture.supplyAsync(() -> {
                try {
                    return api.put(id.toString(), "text/csv",
                            HttpRequest.BodyPublishers.ofInputStream(() -> new HeldStream(CSV, CSV, release)));
                } catch (IOException | InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            });
            awaitState(api, id, UploadState.UPLOADING);

            HttpResponse<String> second = api.put(id, CSV);

            assertThat(second.statusCode()).isEqualTo(409);
            assertThat(second.body()).contains("\"code\":\"UPLOAD_CONFLICT\"");
            release.countDown();
            assertThat(first.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
            DatasetUpload row = row(api, id);
            assertThat(row.staged().sizeBytes()).isEqualTo(2L * CSV.length);
            assertThat(stagingFiles(api, id)).hasSize(1);
        }
    }

    @Test
    void anOversizedPutIs413ReleasesTheClaimAndStoresNothing() throws Exception {
        try (UploadApi api = UploadApi.start("dataorbit.upload.max-bytes=1000")) {
            for (int oversize : List.of(1_001, 5_000)) {
                UUID id = api.initialize("a.csv", 1_000);

                HttpResponse<String> response = api.put(id, new byte[oversize]);

                assertThat(response.statusCode()).as("%d bytes", oversize).isEqualTo(413);
                assertThat(response.body()).isEqualTo("{\"code\":\"UPLOAD_TOO_LARGE\",\"message\":"
                        + "\"The upload is larger than the maximum of 1000 bytes.\",\"datasetId\":\"" + id + "\"}");
                DatasetUpload row = row(api, id);
                assertThat(row.state()).isEqualTo(UploadState.INITIALIZED);
                assertThat(row.attemptId()).isNull();
                assertThat(stagingFiles(api, id)).isEmpty();
                assertThat(events(api, id)).containsExactly("DATASET_INITIALIZED", "UPLOAD_CLAIMED", "UPLOAD_RELEASED");

                assertThat(api.put(id, new byte[1_000]).statusCode()).as("retry at the maximum").isEqualTo(200);
                assertThat(row(api, id).staged().sizeBytes()).isEqualTo(1_000);
            }
        }
    }

    @Test
    void upl03_stagedButNotRecordedIs500KeepsTheBytesAndRequiresRecovery() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.initialize("a.csv", CSV.length);
            try (Connection db = api.schema.connection(); Statement statement = db.createStatement()) {
                statement.execute("""
                        CREATE FUNCTION fail_staged_events() RETURNS trigger LANGUAGE plpgsql AS $$
                        BEGIN
                            IF NEW.event_type = 'UPLOAD_STAGED' THEN RAISE EXCEPTION 'injected commit failure'; END IF;
                            RETURN NEW;
                        END $$""");
                statement.execute("CREATE TRIGGER fail_staged_events BEFORE INSERT ON processing_events"
                        + " FOR EACH ROW EXECUTE FUNCTION fail_staged_events()");
            }

            HttpResponse<String> response = api.put(id, CSV);

            assertThat(response.statusCode()).isEqualTo(500);
            assertThat(response.body()).isEqualTo("{\"code\":\"UPLOAD_RECOVERY_REQUIRED\",\"message\":"
                    + "\"The upload could not be recorded. Its data was kept for recovery; check the dataset status.\","
                    + "\"datasetId\":\"" + id + "\"}");
            DatasetUpload row = row(api, id);
            assertThat(row.state()).isEqualTo(UploadState.RECOVERY_REQUIRED);
            assertThat(row.staged()).isNull();
            List<Path> kept = stagingFiles(api, id);
            assertThat(kept).singleElement()
                    .satisfies(file -> assertThat(file.getFileName().toString()).isEqualTo(row.attemptId() + ".csv"));
            assertThat(Files.readAllBytes(kept.getFirst())).isEqualTo(CSV);
            assertThat(api.put(id, CSV).statusCode()).as("no new attempt over uncertain evidence").isEqualTo(409);
        }
    }

    // ---- helpers ----------------------------------------------------------------------------

    private static DatasetUpload row(UploadApi api, UUID id) {
        return api.app.getBean(UploadCommands.class).find(id).orElseThrow();
    }

    private static Path stagedFile(UploadApi api, DatasetUpload row) {
        return api.root.resolve(row.staged().location().objectKey());
    }

    private static List<Path> stagingFiles(UploadApi api, UUID id) throws IOException {
        Path dir = api.root.resolve("staging/" + id);
        if (!Files.exists(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.toList();
        }
    }

    private static List<String> events(UploadApi api, UUID id) {
        return api.app.getBean(JdbcClient.class)
                .sql("SELECT event_type FROM processing_events WHERE dataset_id = :id ORDER BY event_sequence")
                .param("id", id)
                .query(String.class)
                .list();
    }

    private static void awaitState(UploadApi api, UUID id, UploadState state) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (row(api, id).state() != state) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("dataset never reached " + state);
            }
            Thread.sleep(10);
        }
    }

    /** CSV-like bytes of the given size, produced while read. */
    private static InputStream generated(long size) {
        byte[] line = "12345,some name,123.45\n".getBytes(StandardCharsets.US_ASCII);
        return new InputStream() {
            private long position;

            @Override
            public int read() {
                return position < size ? line[(int) (position++ % line.length)] : -1;
            }

            @Override
            public int read(byte[] target, int offset, int length) {
                if (position >= size) {
                    return -1;
                }
                int n = (int) Math.min(length, size - position);
                for (int i = 0; i < n; i++) {
                    target[offset + i] = line[(int) (position++ % line.length)];
                }
                return n;
            }
        };
    }

    /** Sends {@code head}, then waits for the latch before sending {@code tail}. */
    private static final class HeldStream extends InputStream {
        private final byte[] bytes;
        private final int holdAt;
        private final CountDownLatch release;
        private int position;

        HeldStream(byte[] head, byte[] tail, CountDownLatch release) {
            this.bytes = new byte[head.length + tail.length];
            System.arraycopy(head, 0, bytes, 0, head.length);
            System.arraycopy(tail, 0, bytes, head.length, tail.length);
            this.holdAt = head.length;
            this.release = release;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) == -1 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] target, int offset, int length) throws IOException {
            if (position == holdAt) {
                try {
                    if (!release.await(30, TimeUnit.SECONDS)) {
                        throw new IOException("never released");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
            }
            if (position >= bytes.length) {
                return -1;
            }
            int end = position < holdAt ? holdAt : bytes.length;
            int n = Math.min(length, end - position);
            System.arraycopy(bytes, position, target, offset, n);
            position += n;
            return n;
        }
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static String sha256(InputStream in) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[65_536];
        int n;
        while ((n = in.read(buffer)) != -1) {
            digest.update(buffer, 0, n);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
