package io.github.rakshitsharma0402.dataorbit.processing.api;

import java.io.IOException;

/**
 * The transformation engine of pipelines (specification 02, section 2.7; ADR-0009): sessions on
 * embedded DuckDB, each with its own scratch directory, external access disabled and its
 * configuration locked. It has no database access; callers read and write bytes through
 * {@code storage-api}.
 */
public interface TransformationEngine {

    /** Opens a new, empty session. */
    TransformationSession open() throws IOException;
}
