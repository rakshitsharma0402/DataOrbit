package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv;

import java.util.List;

/**
 * Sees every non-blank record with the line where it begins and its decoded fields, the header
 * first. The conformance suite uses it to prove logical records (CSV-LIN-06); the v2 CSV format
 * provider uses it to detect the schema. The V1 file validator never sets one.
 *
 * <p>Asking for fields costs one {@code String} per field of the current record only; an observer
 * must not keep the list.
 */
@FunctionalInterface
public interface RecordObserver {

    void record(long line, List<String> fields);
}
