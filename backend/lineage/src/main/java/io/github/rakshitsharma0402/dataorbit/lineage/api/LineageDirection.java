package io.github.rakshitsharma0402.dataorbit.lineage.api;

/** Which way a lineage graph is followed from its root version. */
public enum LineageDirection {
    /** Towards the sources the root was created from. */
    UPSTREAM,
    /** Towards the versions created from the root. */
    DOWNSTREAM,
    /** Both ways. */
    BOTH
}
