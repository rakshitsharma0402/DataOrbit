package io.github.rakshitsharma0402.dataorbit.experiment.csv;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

/** One parser candidate behind the experiment's common contract. */
public interface Candidate {

    String name();

    String version();

    /** Who enforces each rule in this candidate's adapter. */
    Map<Rule, Enforcement> enforcement();

    /**
     * Validates raw bytes. Invalid CSV is a {@link Result}, never an exception. An {@link IOException}
     * means the input itself could not be read: an operational failure (handbook chapter 29, DIA-D).
     * The stream is closed in every outcome.
     *
     * @param observer receives decoded records, or {@code null} to skip building field strings
     */
    Result validate(InputStream source, Limits limits, RecordObserver observer) throws IOException;
}
