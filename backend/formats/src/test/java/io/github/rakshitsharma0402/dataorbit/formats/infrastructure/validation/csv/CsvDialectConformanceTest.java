package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.CsvValidationPolicy;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssue;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationOutcome;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationResult;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * The CSV dialect fixtures (v2 book 5.4, ADR-0015 L6): each declared dialect, and each mismatch
 * between a file and the dialect declared for it, against {@link StrictCsvFileValidator#validateStream}.
 * Raw bytes are in {@code src/test/resources/csv-dialects/}, each checked against its SHA-256 in
 * {@code expected.tsv} before use. Manifest columns: id, file, sha256, delimiter ({@code tab} for a
 * tab), comments ({@code hash} or {@code none}), outcome, issues, records, description.
 */
class CsvDialectConformanceTest {

    private static final UUID SUBJECT = UUID.fromString("6f0c7a52-3a1b-4d0e-8c47-2b9e5d1f0a33");
    private static final String DIRECTORY = "/csv-dialects/";

    record DialectFixture(String id, String description, CsvDialect dialect, boolean valid, List<String> issues,
            List<String> records, byte[] bytes) {}

    @TestFactory
    Stream<DynamicTest> dialects() {
        return fixtures().stream().map(f -> DynamicTest.dynamicTest(f.id() + " · " + f.description(), () -> check(f)));
    }

    @Test
    void everyDialectAndMismatchHasAFixture() {
        List<DialectFixture> all = fixtures();
        for (char delimiter : CsvDialect.DELIMITERS.toCharArray()) {
            assertThat(all).as("valid fixture for %s", (int) delimiter)
                    .anyMatch(f -> f.valid() && f.dialect().delimiter() == delimiter);
        }
        assertThat(all).anyMatch(f -> f.valid() && f.dialect().leadingCommentLines());
        assertThat(all.stream().filter(f -> !f.valid()).count()).isGreaterThanOrEqualTo(5);
    }

    @Test
    void theV1DialectIsCommaWithoutComments() {
        assertThat(CsvDialect.V1).isEqualTo(new CsvDialect(',', false));
    }

    private static void check(DialectFixture fixture) throws IOException {
        AtomicBoolean closed = new AtomicBoolean();
        InputStream in = new ByteArrayInputStream(fixture.bytes()) {
            @Override
            public void close() {
                closed.set(true);
            }
        };
        List<String> records = new ArrayList<>();
        ValidationResult result = StrictCsvFileValidator.validateStream(CsvValidationPolicy.DEFAULTS, SUBJECT, in,
                fixture.dialect(), (line, fields) -> records.add(line + ":" + fields));

        assertThat(result.outcome()).as("outcome")
                .isEqualTo(fixture.valid() ? ValidationOutcome.VALID : ValidationOutcome.INVALID);
        assertThat(result.issues()).as("issues").map(CsvDialectConformanceTest::format).isEqualTo(fixture.issues());
        if (fixture.records() != null) {
            assertThat(records).as("logical records").isEqualTo(fixture.records());
        }
        assertThat(closed).as("stream closed").isTrue();
    }

    private static String format(ValidationIssue issue) {
        return issue.code() + "@" + (issue.lineNumber() == null ? "?" : issue.lineNumber());
    }

    static List<DialectFixture> fixtures() {
        String manifest = new String(resource("expected.tsv"), StandardCharsets.UTF_8);
        List<DialectFixture> fixtures = new ArrayList<>();
        for (String line : manifest.split("\n")) {
            if (line.isBlank() || line.startsWith("id\t")) {
                continue;
            }
            String[] c = line.split("\t", -1);
            byte[] bytes = resource(c[1]);
            if (!CsvFixtures.sha256(bytes).equals(c[2])) {
                throw new IllegalStateException("fixture " + c[1] + " does not match its recorded SHA-256");
            }
            char delimiter = c[3].equals("tab") ? '\t' : c[3].charAt(0);
            CsvDialect dialect = new CsvDialect(delimiter, c[4].equals("hash"));
            List<String> issues = c[6].equals("-") ? List.of() : Arrays.asList(c[6].split(";"));
            fixtures.add(new DialectFixture(c[0], c[8], dialect, c[5].equals("VALID"), issues,
                    CsvFixtures.records(c[7]), bytes));
        }
        return fixtures;
    }

    private static byte[] resource(String name) {
        try (InputStream in = CsvDialectConformanceTest.class.getResourceAsStream(DIRECTORY + name)) {
            if (in == null) {
                throw new IllegalStateException("missing fixture " + name);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
