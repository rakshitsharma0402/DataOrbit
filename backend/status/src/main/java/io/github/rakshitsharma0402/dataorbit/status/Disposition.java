package io.github.rakshitsharma0402.dataorbit.status;

/**
 * What a dataset's final object is (handbook chapters 12 and 24). A separate dimension from the
 * upload state and the job state: an EXPIRED dataset keeps its COMPLETED job in history.
 */
public enum Disposition {
    /** No retained final object yet. */
    NONE,
    /** A valid file is retained in its tier and may be downloaded. */
    STORED,
    /** An invalid file is held in quarantine until its expiry. */
    QUARANTINED,
    /** The quarantined bytes were removed after expiry; history is kept. */
    EXPIRED
}
