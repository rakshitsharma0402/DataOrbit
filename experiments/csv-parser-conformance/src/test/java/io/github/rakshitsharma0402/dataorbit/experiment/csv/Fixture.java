package io.github.rakshitsharma0402.dataorbit.experiment.csv;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Set;

/** One workbook fixture: raw bytes, the rules it exercises, its limits and what must come out. */
record Fixture(
        String id,
        String description,
        Set<Rule> rules,
        Limits limits,
        Expected expected,
        Source source,
        String sha256,
        long sizeBytes,
        String unverifiedReason) {

    /** Opens the fixture's raw bytes. */
    @FunctionalInterface
    interface Source {
        InputStream open() throws IOException;
    }

    /** A decoded record expected from the parse, with the physical line it starts on. */
    record ExpectedRecord(long line, List<String> fields) {}

    /**
     * Expected result. {@code records} is {@code null} when only the outcome is checked;
     * {@code operationalFailure} is set when an IOException, not a Result, is the correct outcome.
     */
    record Expected(Result result, List<ExpectedRecord> records, IOException operationalFailure) {

        @Override
        public String toString() {
            return operationalFailure != null ? "IOException (operational)" : result.toString();
        }
    }

    String group() {
        return switch (id.substring(0, 3)) {
            case "LIM" -> "Limits";
            case "DIA" -> "Diagnostics";
            default -> "Dialect";
        };
    }
}
