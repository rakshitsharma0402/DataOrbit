package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv;

import de.siegmar.fastcsv.reader.CommentStrategy;
import de.siegmar.fastcsv.reader.CsvParseException;
import de.siegmar.fastcsv.reader.CsvReader;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.CsvValidationPolicy;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.FileValidator;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssue;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssueCode;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationRequest;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationResult;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.UUID;

/**
 * The strict streaming CSV validator (handbook chapter 08), on FastCSV 4.4.1 (ADR-0004).
 *
 * <p>Three layers, each bounded:
 *
 * <ol>
 *   <li>{@link StrictUtf8Reader}: strict UTF-8, one leading BOM, record start lines, and
 *       whitespace-only lines dropped;
 *   <li>FastCSV, configured strictly: comma, double quote, no comments, nothing after a closing
 *       quote, no unclosed quote, no trimming, CR/LF/CRLF in any mix, the starting line of each
 *       record, and a buffer that bounds one field;
 *   <li>{@link StrictCsvHandler} and {@link RecordRules}: the four limits during tokenization, the
 *       header and column rules, and the issue budget.
 * </ol>
 *
 * <p>The staged file is opened through the Storage API and closed on every outcome. Nothing else is
 * read or changed. A read failure is rethrown as the {@link IOException} it is; it is never
 * reported as invalid CSV.
 */
public final class StrictCsvFileValidator implements FileValidator {

    /** FastCSV 4.4.1's read chunk ({@code StrictCsvParser.CsvBuffer.DEFAULT_READ_SIZE}). */
    static final int READ_CHUNK = 8192;

    /**
     * FastCSV grows its buffer by doubling an {@code int}, which overflows past 2<sup>30</sup> chars;
     * the buffer for a field limit of n is {@code 2n + 3 + READ_CHUNK}.
     */
    static final int MAX_BUFFER = 1 << 30;

    /** The largest field limit this validator can enforce: 536,866,814 UTF-16 code units. */
    public static final long MAX_SUPPORTED_FIELD_UTF16_CODE_UNITS = (MAX_BUFFER - 3L - READ_CHUNK) / 2;

    /** The text of FastCSV's exception when one field outgrows {@code maxBufferSize}. */
    static final String BUFFER_EXCEEDED_MESSAGE = "maximum buffer size";

    private final StorageService storage;
    private final CsvValidationPolicy policy;
    private final RecordObserver observer;

    /**
     * @param storage where staged files are read from
     * @param policy the limits, fixed for this validator's lifetime
     * @throws IllegalArgumentException if the field limit exceeds {@link
     *     #MAX_SUPPORTED_FIELD_UTF16_CODE_UNITS}
     */
    public StrictCsvFileValidator(StorageService storage, CsvValidationPolicy policy) {
        this(storage, policy, null);
    }

    StrictCsvFileValidator(StorageService storage, CsvValidationPolicy policy, RecordObserver observer) {
        this(policy, observer, Objects.requireNonNull(storage, "storage"));
    }

    /** For {@link #validateStream}: no storage, the caller gives the stream. */
    private StrictCsvFileValidator(CsvValidationPolicy policy, RecordObserver observer) {
        this(policy, observer, null);
    }

    private StrictCsvFileValidator(CsvValidationPolicy policy, RecordObserver observer, StorageService storage) {
        this.storage = storage;
        this.policy = Objects.requireNonNull(policy, "policy");
        if (policy.maxFieldUtf16CodeUnits() > MAX_SUPPORTED_FIELD_UTF16_CODE_UNITS) {
            throw new IllegalArgumentException(
                    "maxFieldUtf16CodeUnits must be at most " + MAX_SUPPORTED_FIELD_UTF16_CODE_UNITS);
        }
        this.observer = observer;
    }

    @Override
    public ValidationResult validate(ValidationRequest request) throws IOException {
        Objects.requireNonNull(request, "request");
        try (StorageReadResult file = storage.open(new StorageReadRequest(request.stagedReference()))) {
            return validate(request.datasetId(), file.stream());
        }
    }

    /**
     * Validates one CSV stream against a dialect, closing the stream on every outcome. Used by the
     * v2 CSV format provider; the V1 path above always uses {@link CsvDialect#V1}.
     *
     * @param policy the limits
     * @param subjectId identifies what was validated in the result
     * @param source the content; closed before this returns
     * @param dialect the declared dialect
     * @param recordObserver sees each non-blank record, or {@code null}
     * @return the completed report
     * @throws IOException if the stream cannot be read; never reported as invalid CSV
     */
    public static ValidationResult validateStream(CsvValidationPolicy policy, UUID subjectId, InputStream source,
            CsvDialect dialect, RecordObserver recordObserver) throws IOException {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(dialect, "dialect");
        StrictCsvFileValidator validator = new StrictCsvFileValidator(policy, recordObserver);
        return validator.validate(Objects.requireNonNull(subjectId, "subjectId"), source, dialect);
    }

    private ValidationResult validate(UUID datasetId, InputStream source) throws IOException {
        return validate(datasetId, source, CsvDialect.V1);
    }

    private ValidationResult validate(UUID datasetId, InputStream source, CsvDialect dialect) throws IOException {
        IssueCollector issues = new IssueCollector(policy.maxReportedIssues());
        RecordRules rules = new RecordRules(issues, observer);
        StrictCsvHandler handler = new StrictCsvHandler(policy, rules::wantsFields);
        try (StrictUtf8Reader reader = new StrictUtf8Reader(source, policy.maxFieldUtf16CodeUnits(),
                        dialect.leadingCommentLines());
                CsvReader<StrictCsvHandler.Parsed> csv = CsvReader.builder()
                        .fieldSeparator(dialect.delimiter())
                        .quoteCharacter('"')
                        .commentStrategy(CommentStrategy.NONE)
                        .skipEmptyLines(false)
                        .allowExtraFields(true)
                        .allowMissingFields(true)
                        .allowExtraCharsAfterClosingQuote(false)
                        .allowUnclosedQuote(false)
                        .trimWhitespacesAroundQuotes(false)
                        .detectBomHeader(false)
                        .maxBufferSize(bufferSize())
                        .build(handler, reader)) {
            for (StrictCsvHandler.Parsed record : csv) {
                rules.accept(record);
                if (issues.stopped()) {
                    break;
                }
            }
        } catch (UncheckedIOException e) {
            issues.fatal(finding(e.getCause(), handler));
        } catch (CsvParseException e) {
            issues.fatal(finding(e, handler));
        }
        if (!issues.stopped()) {
            rules.finish();
        }
        return issues.result(datasetId);
    }

    /** {@code 2n + 3 + READ_CHUNK}, at most {@link #MAX_BUFFER} (ADR-0004). */
    private int bufferSize() {
        return (int) (2 * policy.maxFieldUtf16CodeUnits() + 3 + READ_CHUNK);
    }

    /**
     * Turns what stopped tokenization into an issue, or rethrows a read failure.
     *
     * <p>The buffer-exceeded case is recognised by FastCSV's message text: a field whose raw
     * characters outgrow {@code 2n + 3 + READ_CHUNK} has more than n decoded units. A test pins the
     * text; re-run it on every FastCSV upgrade.
     */
    private static ValidationIssue finding(Throwable failure, StrictCsvHandler handler) throws IOException {
        Throwable cause = failure instanceof CsvParseException && failure.getCause() != null
                ? failure.getCause()
                : failure;
        if (cause instanceof UncheckedIOException unchecked) {
            cause = unchecked.getCause();
        }
        return switch (cause) {
            case StrictCsvHandler.Stop stop -> ValidationIssue.of(stop.code(), stop.line());
            case RejectedInput rejected -> ValidationIssue.of(rejected.code(), rejected.line());
            case IOException readFailure -> throw readFailure;
            case CsvParseException parse when String.valueOf(parse.getMessage()).contains(BUFFER_EXCEEDED_MESSAGE) ->
                ValidationIssue.of(ValidationIssueCode.FIELD_TOO_LARGE, handler.line());
            case CsvParseException parse -> ValidationIssue.of(ValidationIssueCode.MALFORMED_CSV, handler.line());
            case RuntimeException unexpected -> throw unexpected;
            default -> throw new IllegalStateException("unexpected tokenizer failure", cause);
        };
    }
}
