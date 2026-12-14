package io.github.rakshitsharma0402.dataorbit.pipelines.api;

/** What started a pipeline run. */
public enum RunTrigger {
    /** A request through the API. */
    MANUAL,
    /** A schedule of the pipeline's active version (#116). */
    SCHEDULE
}
