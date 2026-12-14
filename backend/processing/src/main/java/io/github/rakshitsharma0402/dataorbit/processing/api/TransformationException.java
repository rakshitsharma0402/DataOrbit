package io.github.rakshitsharma0402.dataorbit.processing.api;

import java.util.Objects;

/**
 * A transformation could not be carried out. {@link #code()} is stable and {@link #getMessage()} is
 * safe to show: it never contains data values, file paths or DuckDB's own text.
 */
public final class TransformationException extends Exception {

    /** Why a transformation failed. */
    public enum Code {
        /** A column named by the operation does not exist (plan time or run time). */
        COLUMN_UNKNOWN(false),
        /** A column name would occur twice. */
        COLUMN_DUPLICATE(false),
        /** The inputs of a positional union have different column counts. */
        COLUMN_COUNT_MISMATCH(false),
        /** A value could not be converted, or a filter value does not fit its column. */
        TYPE_MISMATCH(false),
        /** DuckDB refused the SQL of a {@code sql} node. */
        SQL_ERROR(false),
        /**
         * The SQL of a {@code sql} node is not one {@code SELECT} over its own inputs: it reads another
         * table, a table function, a file or a URL, or names an unknown parameter.
         */
        SQL_REFUSED(false),
        /** An input could not be loaded in its format. */
        INPUT_UNREADABLE(false),
        /** The work was interrupted because the node was stopped. */
        INTERRUPTED(true),
        /** DuckDB ran out of memory or scratch space, or another operational limit was reached. */
        RESOURCE_EXHAUSTED(true);

        private final boolean retryable;

        Code(boolean retryable) {
            this.retryable = retryable;
        }

        /** Whether the same work may succeed when tried again. */
        public boolean retryable() {
            return retryable;
        }
    }

    private final Code code;

    public TransformationException(Code code, String safeMessage) {
        super(safeMessage, null, false, false);
        this.code = Objects.requireNonNull(code, "code");
    }

    public Code code() {
        return code;
    }
}
