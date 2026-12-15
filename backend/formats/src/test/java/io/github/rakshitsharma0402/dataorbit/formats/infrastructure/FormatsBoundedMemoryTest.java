package io.github.rakshitsharma0402.dataorbit.formats.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.formats.api.FormatOptions;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatReport;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.CsvValidationPolicy;
import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Inputs at the upload size limit (250 MB) under a capped heap: runs only in the
 * {@code bounded-memory} Surefire execution, with {@code -Xmx64m}. Inputs are generated as they are
 * read; nothing is written.
 */
@Tag("bounded-memory")
class FormatsBoundedMemoryTest {

    private static final long MB = 1_000_000;

    @BeforeAll
    static void theHeapIsReallyCapped() {
        assertThat(Runtime.getRuntime().maxMemory()).as("run with -Xmx64m").isLessThanOrEqualTo(64L * 1024 * 1024);
    }

    @Test
    void a250MbSemicolonCsvWithCommentLinesCompletes() throws IOException {
        CsvFormatProvider csv = new CsvFormatProvider(CsvValidationPolicy.DEFAULTS);
        Generated input = Generated.of("# exported\nid;name;amount\n", "12345;some name;123.45\n", 250 * MB, "");

        FormatReport report = csv.validate(input, csv.options(Map.of("delimiter", ";", "comments", "hash")));

        assertThat(report.valid()).isTrue();
        assertThat(report.records()).isGreaterThan(10_000_000);
        assertThat(input.closed()).isTrue();
    }

    @Test
    void a250MbJsonArrayCompletes() throws IOException {
        JsonFormatProvider json = JsonFormatProvider.json(JsonLimits.DEFAULTS);
        Generated input = Generated.of("[", "{\"id\": 12345, \"name\": \"some name\", \"tags\": [1, 2]},\n", 250 * MB,
                "{\"id\": 1}]");

        FormatReport report = json.validate(input, FormatOptions.NONE);

        assertThat(report.valid()).isTrue();
        assertThat(input.closed()).isTrue();
    }

    @Test
    void a250MbJsonLinesFileCompletes() throws IOException {
        JsonFormatProvider jsonl = JsonFormatProvider.jsonLines(JsonLimits.DEFAULTS);
        Generated input = Generated.of("", "{\"id\": 12345, \"name\": \"some name\", \"nested\": {\"a\": [1]}}\n", 250 * MB, "");

        FormatReport report = jsonl.validate(input, FormatOptions.NONE);

        assertThat(report.valid()).isTrue();
        assertThat(report.records()).isGreaterThan(3_000_000);
    }

    @Test
    void oneHugeJsonRecordStopsWithoutBeingHeld() throws IOException {
        JsonFormatProvider json = JsonFormatProvider.json(JsonLimits.DEFAULTS);
        Generated input = Generated.of("[{\"values\": [", "1234567890,", 250 * MB, "1]}]");

        FormatReport report = json.validate(input, FormatOptions.NONE);

        assertThat(report.valid()).isFalse();
        assertThat(report.issues()).extracting(issue -> issue.code()).containsExactly("RECORD_TOO_LARGE");
    }

    @Test
    void oneHugeJsonLineIsReportedWithoutBeingHeld() throws IOException {
        JsonFormatProvider jsonl = JsonFormatProvider.jsonLines(JsonLimits.DEFAULTS);
        Generated input = Generated.of("{\"a\": 1}\n{\"values\": [", "1234567890,", 250 * MB, "1]}\n{\"a\": 2}\n");

        FormatReport report = jsonl.validate(input, FormatOptions.NONE);

        assertThat(report.issues()).extracting(issue -> issue.code() + "@" + issue.lineNumber())
                .containsExactly("RECORD_TOO_LARGE@2");
    }

    @Test
    void manyInvalidJsonLinesKeepABoundedReport() throws IOException {
        JsonFormatProvider jsonl = JsonFormatProvider.jsonLines(JsonLimits.DEFAULTS);
        Generated input = Generated.of("", "[1]\n", 250 * MB, "");

        FormatReport report = jsonl.validate(input, FormatOptions.NONE);

        assertThat(report.issues()).hasSize(JsonLimits.DEFAULTS.maxReportedIssues());
        assertThat(report.issuesTruncated()).isTrue();
    }
}
