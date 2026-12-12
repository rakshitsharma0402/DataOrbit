package io.github.rakshitsharma0402.dataorbit.processing.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.formats.api.FormatOptions;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatReport;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A Parquet file at the upload size limit (about 250 MB) checked with a 64 MiB Java heap and a 128 MB
 * DuckDB memory limit: the stream is spooled, never held, and DuckDB streams the rows.
 */
@Tag("bounded-memory")
class ParquetBoundedMemoryTest {

    @TempDir
    static Path temp;

    @BeforeAll
    static void theHeapIsReallyCapped() {
        assertThat(Runtime.getRuntime().maxMemory()).as("run with -Xmx64m").isLessThanOrEqualTo(64L * 1024 * 1024);
    }

    @Test
    void aParquetFileAtTheUploadLimitCompletes() throws Exception {
        Path file = ParquetFiles.write(temp.resolve("large.parquet"),
                "SELECT i AS id, md5(i::VARCHAR) || md5((i * 7)::VARCHAR) || md5((i * 13)::VARCHAR) AS payload"
                        + " FROM range(2400000) t(i)");
        long size = Files.size(file);
        assertThat(size).isBetween(200_000_000L, 250_000_000L);
        Path work = Files.createDirectory(temp.resolve("work"));
        ParquetFormatProvider parquet = new ParquetFormatProvider(new DuckDbSettings(work, "128MB", 2, 250_000_000L));

        FormatReport report;
        try (InputStream in = Files.newInputStream(file)) {
            report = parquet.validate(in, FormatOptions.NONE);
        }

        assertThat(report.valid()).isTrue();
        assertThat(report.records()).isEqualTo(2_400_000);
    }
}
