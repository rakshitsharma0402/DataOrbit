package io.github.rakshitsharma0402.dataorbit.lineage.api;

/** How a target version came from its source (specification 03, section 3.7). */
public enum LineageRelation {
    /** Ingested from an external source, such as an uploaded file (M3). */
    INGESTED_FROM,
    /** Derived from another version by a pipeline node (M4). */
    DERIVED_FROM
}
