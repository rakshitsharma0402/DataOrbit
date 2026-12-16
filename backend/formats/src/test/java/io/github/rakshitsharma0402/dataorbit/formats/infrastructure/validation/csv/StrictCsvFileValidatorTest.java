package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv;

import static io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv.StagedFiles.DATASET;
import static io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv.StagedFiles.STAGED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.siegmar.fastcsv.reader.CsvParseException;
import de.siegmar.fastcsv.reader.CsvReader;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.CsvValidationPolicy;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssue;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssueCode;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationOutcome;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationRequest;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationResult;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The validator's own behaviour; the dialect itself is covered by {@code CsvConformanceTest}. */
class StrictCsvFileValidatorTest {

    private static final CsvValidationPolicy SMALL = new CsvValidationPolicy(3, 20, 3, 3);

    @Test
    void validatesAStagedFileAndReportsTheDataset() throws IOException {
        ValidationResult result = validate("id,name\n1,a\r\n2,\"b,c\"\n", CsvValidationPolicy.DEFAULTS);

        assertThat(result.datasetId()).isEqualTo(DATASET);
        assertThat(result.outcome()).isEqualTo(ValidationOutcome.VALID);
        assertThat(result.issues()).isEmpty();
        assertThat(result.issuesTruncated()).isFalse();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"a,b\n1,2\n", "a,a\n", "\"x\n", "", "a,b\n1\n2\n3\n4\n5\n"})
    void closesTheStagedStreamOnEveryOutcome(String csv) throws IOException {
        StagedFiles staged = StagedFiles.of(csv.getBytes(StandardCharsets.UTF_8));

        new StrictCsvFileValidator(staged, SMALL).validate(new ValidationRequest(DATASET, STAGED));

        assertThat(staged.opened()).isEqualTo(1);
        assertThat(staged.allClosed()).isTrue();
    }

    @Test
    void closesTheStagedStreamAfterAnEncodingError() throws IOException {
        StagedFiles staged = StagedFiles.of(new byte[] {'a', '\n', (byte) 0xFF});

        ValidationResult result =
                new StrictCsvFileValidator(staged, SMALL).validate(new ValidationRequest(DATASET, STAGED));

        assertThat(result.issues()).containsExactly(ValidationIssue.of(ValidationIssueCode.INVALID_ENCODING, 2));
        assertThat(staged.allClosed()).isTrue();
    }

    @ParameterizedTest(name = "fails after {0} bytes")
    @ValueSource(ints = {0, 5, 9000})
    void diaD_aReadFailureIsRethrownNotReportedAsInvalid(int goodBytes) {
        StorageException readFailed = new StorageException(StorageFailure.READ_FAILED, "read failed");
        byte[] prefix = ("id,v\n" + "1,x\n".repeat(goodBytes / 4)).substring(0, goodBytes).getBytes(StandardCharsets.UTF_8);
        StagedFiles staged = StagedFiles.of(
                () -> new SequenceInputStream(new ByteArrayInputStream(prefix), failing(readFailed)), goodBytes);

        assertThatThrownBy(() -> new StrictCsvFileValidator(staged, CsvValidationPolicy.DEFAULTS)
                        .validate(new ValidationRequest(DATASET, STAGED)))
                .isSameAs(readFailed);
        assertThat(staged.allClosed()).isTrue();
    }

    @Test
    void aMissingStagedObjectIsAnOperationalFailure() {
        StagedFiles staged = StagedFiles.of(new byte[0]);
        StorageReference other = new StorageReference("local", "staging/" + DATASET + "/other.csv");

        assertThatThrownBy(() -> new StrictCsvFileValidator(staged, SMALL).validate(new ValidationRequest(DATASET, other)))
                .isInstanceOfSatisfying(
                        StorageException.class, e -> assertThat(e.failure()).isEqualTo(StorageFailure.OBJECT_NOT_FOUND));
        assertThat(staged.opened()).isZero();
    }

    @Test
    void aFieldThatOutgrowsTheTokenizerBufferIsFieldTooLarge() throws IOException {
        int beyondBuffer = 2 * 3 + 3 + StrictCsvFileValidator.READ_CHUNK + 100;

        assertThat(validate("a,b\n1,\"" + "x".repeat(beyondBuffer), SMALL).issues())
                .containsExactly(ValidationIssue.of(ValidationIssueCode.FIELD_TOO_LARGE, 2));
        assertThat(validate("a,b\n1," + "x".repeat(beyondBuffer) + "\n", SMALL).issues())
                .containsExactly(ValidationIssue.of(ValidationIssueCode.FIELD_TOO_LARGE, 2));
    }

    /** Pins the FastCSV message the adapter recognises. If this fails after an upgrade, fix the mapping. */
    @Test
    void fastCsvStillReportsAnExceededBufferWithTheRecognisedMessage() {
        assertThatThrownBy(() -> {
                    // Through a Reader, as the validator uses it; a String source is read without the buffer.
                    try (CsvReader<?> csv = CsvReader.builder()
                            .maxBufferSize(16)
                            .ofCsvRecord(new StringReader("\"" + "x".repeat(100_000)))) {
                        csv.forEach(record -> {});
                    }
                })
                .isInstanceOf(CsvParseException.class)
                .hasMessageContaining(StrictCsvFileValidator.BUFFER_EXCEEDED_MESSAGE);
    }

    @Test
    void theRecordObserverSeesDecodedRecordsWithTheirStartingLines() throws IOException {
        List<String> seen = new ArrayList<>();
        StagedFiles staged = StagedFiles.of("\n  \na,b\r\n\"x\ny\",\"q\"\"\"\n".getBytes(StandardCharsets.UTF_8));

        new StrictCsvFileValidator(staged, CsvValidationPolicy.DEFAULTS, (line, fields) -> seen.add(line + ":" + fields))
                .validate(new ValidationRequest(DATASET, STAGED));

        assertThat(seen).containsExactly("3:[a, b]", "4:[x\ny, q\"]");
    }

    @Test
    void acceptsTheLargestSupportedFieldLimitAndRejectsOneMore() {
        StagedFiles staged = StagedFiles.of(new byte[0]);
        long max = StrictCsvFileValidator.MAX_SUPPORTED_FIELD_UTF16_CODE_UNITS;

        assertThat(max).isEqualTo(536_866_814L);
        new StrictCsvFileValidator(staged, new CsvValidationPolicy(max, 4_194_304, 1_000, 100));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new StrictCsvFileValidator(staged, new CsvValidationPolicy(max + 1, 4_194_304, 1_000, 100)));
    }

    @Test
    void rejectsNulls() {
        StagedFiles staged = StagedFiles.of(new byte[0]);

        assertThatNullPointerException().isThrownBy(() -> new StrictCsvFileValidator(null, SMALL));
        assertThatNullPointerException().isThrownBy(() -> new StrictCsvFileValidator(staged, null));
        assertThatNullPointerException().isThrownBy(() -> new StrictCsvFileValidator(staged, SMALL).validate(null));
    }

    private static ValidationResult validate(String csv, CsvValidationPolicy policy) throws IOException {
        StagedFiles staged = StagedFiles.of(csv.getBytes(StandardCharsets.UTF_8));
        ValidationResult result = new StrictCsvFileValidator(staged, policy).validate(new ValidationRequest(DATASET, STAGED));
        assertThat(staged.allClosed()).isTrue();
        return result;
    }

    private static InputStream failing(IOException failure) {
        return new InputStream() {
            @Override
            public int read() throws IOException {
                throw failure;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                throw failure;
            }
        };
    }
}
