package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv;

/**
 * The declared shape of a CSV file beyond the strict V1 rules (v2 book 5.4, ADR-0015 L6): the field
 * delimiter and whether leading {@code #} comment lines are allowed. Everything else stays strict:
 * UTF-8, an optional leading byte order mark, double quotes, CR, LF and CRLF line endings, a header
 * with unique names and a constant field count.
 *
 * <p>A comment line starts with {@code #} in its first column and appears before the header; it may
 * be preceded by blank lines and other comment lines. Comment lines are dropped like blank lines, so
 * line numbers stay right and they never count toward the record limit. A {@code #} line after the
 * header is data. With comment lines not allowed, a leading {@code #} line is the header.
 *
 * @param delimiter one of {@code ,} {@code ;} {@code |} or tab
 * @param leadingCommentLines whether {@code #} lines before the header are comments
 */
public record CsvDialect(char delimiter, boolean leadingCommentLines) {

    /** The strict V1 dialect: comma, no comment lines. */
    public static final CsvDialect V1 = new CsvDialect(',', false);

    /** The delimiters a dialect may declare. */
    public static final String DELIMITERS = ",;|\t";

    public CsvDialect {
        if (DELIMITERS.indexOf(delimiter) < 0) {
            throw new IllegalArgumentException("unsupported delimiter");
        }
    }
}
