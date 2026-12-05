package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * A maximum-size (250,000,000 byte) valid CSV through the whole pipeline, upload, Execute and
 * download, with the application and this test sharing one JVM capped at 128 MiB of heap. The file is
 * generated as it is sent and hashed as it is received, so the test itself holds no copy: a run that
 * completes with matching SHA-256 shows that no step of the application buffers the whole file.
 *
 * <p>Opt-in: it runs only with the {@code large-file} Maven profile
 * ({@code mvn -f backend/pom.xml -P large-file verify}). Peak heap, GC and timings are printed and
 * written to {@code dataorbit-app/target/large-file-report.txt}; they are recorded, not asserted.
 */
@Tag("large-file")
class LargeFileEndToEndTest {

    /** Exact decimal bytes: the configured maximum upload size, {@code dataorbit.upload.max-bytes}. */
    private static final long MAX_UPLOAD_BYTES = 250_000_000L;
    private static final long HEAP_CAP = 128L * 1024 * 1024;

    @BeforeAll
    static void theHeapIsReallyCapped() {
        assertThat(Runtime.getRuntime().maxMemory()).as("run with -Xmx128m").isLessThanOrEqualTo(HEAP_CAP);
    }

    @Test
    void a250MbUploadExecutesAndDownloadsWithExactBytesUnderA128MibHeap() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            HttpClient http = HttpClient.newHttpClient();
            String base = "http://127.0.0.1:" + api.port();
            UUID id = api.initialize("large.csv", MAX_UPLOAD_BYTES);
            resetPeaks();
            long started = System.nanoTime();

            GeneratedCsv upload = new GeneratedCsv(MAX_UPLOAD_BYTES);
            HttpResponse<String> put = http.send(HttpRequest.newBuilder(URI.create(base + "/api/v1/uploads/" + id + "/content"))
                            .header("Content-Type", "text/csv")
                            .PUT(HttpRequest.BodyPublishers.fromPublisher(
                                    HttpRequest.BodyPublishers.ofInputStream(() -> upload), MAX_UPLOAD_BYTES))
                            .timeout(Duration.ofMinutes(10))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            long uploaded = System.nanoTime();
            String sent = upload.sha256();
            assertThat(put.statusCode()).as(put.body()).isEqualTo(200);
            assertThat(upload.produced()).isEqualTo(MAX_UPLOAD_BYTES);
            assertThat(put.body()).contains("\"sizeBytes\":" + MAX_UPLOAD_BYTES).contains("\"sha256Checksum\":\"" + sent + "\"");

            HttpResponse<String> execute = api.execute(id.toString());
            long executed = System.nanoTime();
            assertThat(execute.statusCode()).as(execute.body()).isEqualTo(200);
            assertThat(execute.body()).contains("\"state\":\"COMPLETED\"");
            JdbcClient jdbc = JdbcClient.create(api.app.getBean(javax.sql.DataSource.class));
            assertThat(jdbc.sql("SELECT disposition || '|' || storage_tier FROM datasets WHERE dataset_id = :id")
                    .param("id", id).query(String.class).single()).isEqualTo("STORED|COLD");

            HttpResponse<InputStream> download = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/v1/datasets/" + id + "/download")).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            assertThat(download.statusCode()).isEqualTo(200);
            MessageDigest received = sha256();
            long receivedBytes = 0;
            try (InputStream body = download.body()) {
                byte[] buffer = new byte[64 * 1024];
                for (int n; (n = body.read(buffer)) != -1; ) {
                    received.update(buffer, 0, n);
                    receivedBytes += n;
                }
            }
            long downloaded = System.nanoTime();

            assertThat(receivedBytes).isEqualTo(MAX_UPLOAD_BYTES);
            assertThat(HexFormat.of().formatHex(received.digest())).isEqualTo(sent);
            report(sent, started, uploaded, executed, downloaded);
        }
    }

    private static void resetPeaks() {
        System.gc();
        heapPools().forEach(MemoryPoolMXBean::resetPeakUsage);
    }

    private static List<MemoryPoolMXBean> heapPools() {
        return ManagementFactory.getMemoryPoolMXBeans().stream().filter(p -> p.getType() == MemoryType.HEAP).toList();
    }

    private static void report(String sha256, long started, long uploaded, long executed, long downloaded) throws IOException {
        long peak = heapPools().stream().mapToLong(p -> p.getPeakUsage().getUsed()).sum();
        long collections = 0;
        long collectionMillis = 0;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            collections += Math.max(0, gc.getCollectionCount());
            collectionMillis += Math.max(0, gc.getCollectionTime());
        }
        String report = String.format(Locale.ROOT, """
                DataOrbit large-file run (LargeFileEndToEndTest)
                file: %,d bytes, generated valid CSV, SHA-256 %s
                heap cap (-Xmx): %.1f MiB, shared by the application and the test client
                peak heap used (sum of heap pool peaks, an upper bound): %.1f MiB
                GC since JVM start: %d collections, %d ms
                upload (PUT, stream and stage): %.1f s
                Execute (validate, classify COLD, verified copy): %.1f s
                download (stream and hash): %.1f s
                total: %.1f s
                java: %s, %s %s
                """,
                MAX_UPLOAD_BYTES, sha256, mib(Runtime.getRuntime().maxMemory()), mib(peak), collections, collectionMillis,
                seconds(uploaded - started), seconds(executed - uploaded), seconds(downloaded - executed),
                seconds(downloaded - started), Runtime.version(), System.getProperty("os.name"), System.getProperty("os.arch"));
        System.out.println(report);
        Path target = Path.of("target");
        if (Files.isDirectory(target)) {
            Files.writeString(target.resolve("large-file-report.txt"), report, StandardCharsets.UTF_8);
        }
    }

    private static double mib(long bytes) {
        return bytes / (1024.0 * 1024.0);
    }

    private static double seconds(long nanos) {
        return nanos / 1_000_000_000.0;
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * A valid CSV of exactly {@code size} bytes, produced as it is read and hashed on the way: a header,
     * then fixed-width rows {@code 0000000001,some name,123.45}, the last row narrowed to fit exactly.
     */
    static final class GeneratedCsv extends InputStream {
        private static final byte[] HEADER = "id,name,amount\n".getBytes(StandardCharsets.US_ASCII);
        private static final String TAIL = ",some name,123.45\n";
        private static final int ID_WIDTH = 10;
        private static final int ROW = ID_WIDTH + TAIL.length();

        private final long size;
        private final MessageDigest digest = LargeFileEndToEndTest.sha256();
        private final long fullRows;
        private final int lastIdWidth;
        private byte[] chunk = HEADER;
        private int position;
        private long row;
        private long produced;

        GeneratedCsv(long size) {
            this.size = size;
            long body = size - HEADER.length;
            long rows = body / ROW;
            long rest = body % ROW;
            if (rest > 0 && rest <= TAIL.length()) {
                rows--;
                rest += ROW;
            }
            this.fullRows = rows;
            this.lastIdWidth = (int) (rest == 0 ? 0 : rest - TAIL.length());
        }

        @Override
        public int read() {
            byte[] one = new byte[1];
            return read(one, 0, 1) == -1 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            if (length == 0) {
                return 0;
            }
            int written = 0;
            while (written < length) {
                if (position == chunk.length && !nextChunk()) {
                    break;
                }
                int n = Math.min(length - written, chunk.length - position);
                System.arraycopy(chunk, position, buffer, offset + written, n);
                digest.update(chunk, position, n);
                position += n;
                written += n;
            }
            produced += written;
            return written == 0 ? -1 : written;
        }

        private boolean nextChunk() {
            int width;
            if (row < fullRows) {
                width = ID_WIDTH;
            } else if (row == fullRows && lastIdWidth > 0) {
                width = lastIdWidth;
            } else {
                return false;
            }
            row++;
            String id = Long.toString(row);
            String padded = "0".repeat(Math.max(0, width - id.length())) + id.substring(Math.max(0, id.length() - width));
            chunk = (padded + TAIL).getBytes(StandardCharsets.US_ASCII);
            position = 0;
            return true;
        }

        long produced() {
            return produced;
        }

        String sha256() {
            if (produced != size) {
                throw new IllegalStateException("not fully read: " + produced + " of " + size);
            }
            return HexFormat.of().formatHex(digest.digest());
        }
    }
}
