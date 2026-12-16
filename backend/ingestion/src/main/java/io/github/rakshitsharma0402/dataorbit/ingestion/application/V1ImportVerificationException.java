package io.github.rakshitsharma0402.dataorbit.ingestion.application;

import java.util.List;

/** Stored objects of the V1 data migration differ from their records; startup stops. */
public final class V1ImportVerificationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public V1ImportVerificationException(int differing, int total, List<String> examples) {
        super(differing + " of " + total + " stored objects of the V1 data migration differ from their records ("
                + String.join("; ", examples) + "). Nothing was changed. Stop DataOrbit and restore the V1 backup,"
                + " or put the original files back under the storage root, then start again.");
    }
}
