package io.github.rakshitsharma0402.dataorbit.experiment.csv;

import java.util.List;

/** Receives each non-blank logical record's decoded fields. Used only by content checks on small fixtures. */
@FunctionalInterface
public interface RecordObserver {
    void record(long startLine, List<String> fields);
}
