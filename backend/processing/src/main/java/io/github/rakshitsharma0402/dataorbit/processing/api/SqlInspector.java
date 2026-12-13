package io.github.rakshitsharma0402.dataorbit.processing.api;

/**
 * Parses pipeline SQL with DuckDB's own parser (ADR-0009, specification 06, section 4) and reports
 * what the statement is and what it reads, without running it and without any data. Pipelines use
 * it to check that a {@code sql} node is one {@code SELECT} over its input tables only.
 */
public interface SqlInspector {

    /**
     * Parses one query text. Never throws for an invalid query: the result says why it is invalid.
     *
     * @param query the text of a {@code sql} node
     */
    SqlInspection inspect(String query);
}
