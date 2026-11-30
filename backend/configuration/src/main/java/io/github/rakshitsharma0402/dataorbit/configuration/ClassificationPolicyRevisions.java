package io.github.rakshitsharma0402.dataorbit.configuration;

/**
 * Immutable classification-policy history (handbook chapters 13 and 14). Configuration owns this
 * port; the PostgreSQL adapter is assembled in the application module.
 */
public interface ClassificationPolicyRevisions {

    /**
     * The revision for the effective thresholds: the latest revision if it has exactly these
     * thresholds, otherwise a newly recorded revision numbered one above the latest (1 for the
     * first). Existing revisions are never changed.
     */
    PolicyRevision recordIfChanged(long hotMaxBytes, long warmMaxBytes);
}
