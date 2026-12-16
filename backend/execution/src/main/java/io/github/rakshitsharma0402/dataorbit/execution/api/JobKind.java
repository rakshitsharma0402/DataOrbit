package io.github.rakshitsharma0402.dataorbit.execution.api;

/** The kinds of durable job (specification 03, section 3.6). Each kind has exactly one {@link JobHandler}. */
public enum JobKind {
    /** Validates, classifies and registers an ingested file (M3). */
    INGESTION,
    /** Runs one version of a pipeline (M4). */
    PIPELINE_RUN,
    /** Exports an asset version (M5). */
    EXPORT,
    /** Records the schemas of the versions migrated from V1, once, after the migration (M6). */
    SCHEMA_BACKFILL
}
