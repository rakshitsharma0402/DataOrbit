package io.github.rakshitsharma0402.dataorbit.storage.api;

import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.STAGED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import org.junit.jupiter.api.Test;

class StorageReadContractsTest {

    /** Records whether it was closed. */
    private static final class TrackingStream extends FilterInputStream {
        boolean closed;

        TrackingStream() {
            super(new ByteArrayInputStream(new byte[] {1, 2, 3}));
        }

        @Override
        public void close() throws IOException {
            closed = true;
            super.close();
        }
    }

    @Test
    void readRequestRequiresAReference() {
        assertThat(new StorageReadRequest(STAGED).reference()).isEqualTo(STAGED);
        assertThatThrownBy(() -> new StorageReadRequest(null)).hasMessage("reference");
    }

    @Test
    void closingTheResultClosesTheStream() throws IOException {
        TrackingStream stream = new TrackingStream();

        try (StorageReadResult result = new StorageReadResult(stream, 3, "a.csv")) {
            assertThat(result.stream().readNBytes(3)).containsExactly(1, 2, 3);
        }

        assertThat(stream.closed).isTrue();
    }

    @Test
    void theStreamIsClosedEvenWhenTheConsumerThrows() {
        TrackingStream stream = new TrackingStream();

        assertThatThrownBy(() -> {
                    try (StorageReadResult ignored = new StorageReadResult(stream, 3, "a.csv")) {
                        throw new IllegalStateException("validation failed");
                    }
                })
                .hasMessage("validation failed");
        assertThat(stream.closed).isTrue();
    }

    @Test
    void readResultRejectsMissingOrInvalidMetadata() {
        InputStream stream = InputStream.nullInputStream();

        assertThatThrownBy(() -> new StorageReadResult(null, 0, "a.csv")).hasMessage("stream");
        assertThatThrownBy(() -> new StorageReadResult(stream, -1, "a.csv"))
                .hasMessage("sizeBytes must not be negative");
        assertThatThrownBy(() -> new StorageReadResult(stream, 0, "")).hasMessage("filename must not be blank");
        assertThatThrownBy(() -> new StorageReadResult(stream, 0, null)).hasMessage("filename");
    }
}
