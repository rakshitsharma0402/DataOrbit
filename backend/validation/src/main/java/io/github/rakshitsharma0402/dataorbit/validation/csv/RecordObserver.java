package io.github.rakshitsharma0402.dataorbit.validation.csv;

import java.util.List;

/**
 * Test seam: sees every non-blank record with the line where it begins and its decoded fields, so
 * the conformance suite can prove logical records (CSV-LIN-06). Production code never sets one.
 */
@FunctionalInterface
interface RecordObserver {

    void record(long line, List<String> fields);
}
