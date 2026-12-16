package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv;

import static io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv.StagedFiles.DATASET;
import static io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv.StagedFiles.STAGED;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.CsvValidationPolicy;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssue;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssueCode;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationOutcome;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationRequest;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationResult;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Large and pathological inputs under a capped heap (handbook chapter 08, ADR-0004). This class runs
 * only in the {@code bounded-memory} Surefire execution, with {@code -Xmx64m}: an input that completes
 * or stops correctly there cannot have been held in memory. Inputs are generated as they are read; no
 * file is written. Timings are not asserted.
 */
@Tag("bounded-memory")
class BoundedMemoryTest {

    private static final long MB = 1_000_000;
    private static final long HEAP_CAP = 64L * 1024 * 1024;

    @BeforeAll
    static void theHeapIsReallyCapped() {
        assertThat(Runtime.getRuntime().maxMemory()).as("run with -Xmx64m").isLessThanOrEqualTo(HEAP_CAP);
    }

    @Test
    void aValid250MbFileCompletes() throws IOException {
        Generated input = Generated.of("id,name,amount\n").then("12345,some name,123.45\n", 250 * MB);

        ValidationResult result = validate(input);

        assertThat(result.outcome()).isEqualTo(ValidationOutcome.VALID);
        assertThat(result.issues()).isEmpty();
    }

    @Test
    void aValid50MbFileWithTheMaximumOfColumnsCompletes() throws IOException {
        String header = IntStream.range(0, 1_000).mapToObj(i -> "c" + i).collect(Collectors.joining(",")) + "\n";
        String row = "x,".repeat(999) + "x\n";

        ValidationResult result = validate(Generated.of(header).then(row, 50 * MB));

        assertThat(result.outcome()).isEqualTo(ValidationOutcome.VALID);
    }

    @Test
    void anUnterminatedQuoteOver250MbStopsAtTheField() throws IOException {
        assertThat(validate(Generated.of("a,b\n1,\"").then("x", 250 * MB)).issues())
                .containsExactly(ValidationIssue.of(ValidationIssueCode.FIELD_TOO_LARGE, 2));
    }

    @Test
    void aSingle250MbFieldStopsAtTheField() throws IOException {
        assertThat(validate(Generated.of("a\n").then("x", 250 * MB).then("\n", 1)).issues())
                .containsExactly(ValidationIssue.of(ValidationIssueCode.FIELD_TOO_LARGE, 2));
    }

    @Test
    void a250MbRecordOfLegalFieldsStopsAtTheRecordLimit() throws IOException {
        String field = "y".repeat(900_000) + ",";

        assertThat(validate(Generated.of("a\n").then(field, 250 * MB)).issues())
                .containsExactly(ValidationIssue.of(ValidationIssueCode.RECORD_TOO_LARGE, 2));
    }

    @Test
    void a250MbWhitespaceOnlyLineIsIgnored() throws IOException {
        ValidationResult result = validate(Generated.of("a\n1\n").then(" \t", 250 * MB).then("\n2\n", 1));

        assertThat(result.outcome()).isEqualTo(ValidationOutcome.VALID);
        assertThat(result.issues()).isEmpty();
    }

    @Test
    void invalidUtf8After100MbIsReportedAtItsLine() throws IOException {
        String row = "12345,some name\n";
        long rows = 100 * MB / row.length();
        Generated input = Generated.of("id,name\n").then(row, rows * row.length()).thenBytes(new byte[] {(byte) 0xFF}, 1);

        assertThat(validate(input).issues())
                .containsExactly(ValidationIssue.of(ValidationIssueCode.INVALID_ENCODING, rows + 2));
    }

    @Test
    void a250MbFileOfBrokenRowsStopsOnceTheReportIsFull() throws IOException {
        ValidationResult result = validate(Generated.of("a,b\n").then("1\n", 250 * MB));

        assertThat(result.issues()).hasSize(CsvValidationPolicy.DEFAULT_MAX_REPORTED_ISSUES);
        assertThat(result.issuesTruncated()).isTrue();
    }

    private static ValidationResult validate(Generated input) throws IOException {
        StagedFiles staged = StagedFiles.of(input::open, input.size());
        ValidationResult result = new StrictCsvFileValidator(staged, CsvValidationPolicy.DEFAULTS)
                .validate(new ValidationRequest(DATASET, STAGED));
        assertThat(staged.allClosed()).isTrue();
        return result;
    }

    /** A file described as repeated byte patterns, produced while it is read. */
    private record Generated(List<Part> parts) {

        /** {@code unit} repeated until {@code bytes} bytes (rounded up to whole units). */
        private record Part(byte[] unit, long repeats) {}

        static Generated of(String text) {
            return new Generated(List.of()).then(text, text.length());
        }

        Generated then(String unit, long bytes) {
            return thenBytes(unit.getBytes(StandardCharsets.UTF_8), bytes);
        }

        Generated thenBytes(byte[] unit, long bytes) {
            List<Part> more = new java.util.ArrayList<>(parts);
            more.add(new Part(unit, (bytes + unit.length - 1) / unit.length));
            return new Generated(List.copyOf(more));
        }

        long size() {
            return parts.stream().mapToLong(p -> p.unit().length * p.repeats()).sum();
        }

        InputStream open() {
            return new InputStream() {
                private int part;
                private long repeat;
                private int offset;

                @Override
                public int read() {
                    byte[] one = new byte[1];
                    return read(one, 0, 1) == -1 ? -1 : one[0] & 0xff;
                }

                @Override
                public int read(byte[] target, int off, int len) {
                    int written = 0;
                    while (written < len && part < parts.size()) {
                        Part current = parts.get(part);
                        int n = Math.min(len - written, current.unit().length - offset);
                        System.arraycopy(current.unit(), offset, target, off + written, n);
                        written += n;
                        offset += n;
                        if (offset == current.unit().length) {
                            offset = 0;
                            if (++repeat == current.repeats()) {
                                repeat = 0;
                                part++;
                            }
                        }
                    }
                    return written == 0 && len > 0 ? -1 : written;
                }
            };
        }
    }
}
