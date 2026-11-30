package io.github.rakshitsharma0402.dataorbit.experiment.csv;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.abort;

import io.github.rakshitsharma0402.dataorbit.experiment.csv.Fixture.ExpectedRecord;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DynamicContainer;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * Runs every fixture against every candidate. A FAIL verdict fails its JUnit test; UNVERIFIED is
 * skipped with its reason. Results go to target/results/conformance.md.
 */
class ConformanceTest {

    static final List<Candidate> CANDIDATES = List.of(new FastCsvCandidate(), new UnivocityCandidate());

    /** candidate name → fixture id → outcome, in run order. */
    private static final Map<String, Map<String, String[]>> OUTCOMES = Collections.synchronizedMap(new LinkedHashMap<>());

    @TestFactory
    Stream<DynamicContainer> everyFixtureAgainstEveryCandidate() {
        List<Fixture> fixtures = Fixtures.all();
        return CANDIDATES.stream().map(candidate -> DynamicContainer.dynamicContainer(
                candidate.name() + " " + candidate.version(),
                fixtures.stream().map(fixture -> DynamicTest.dynamicTest(
                        fixture.id() + " " + fixture.description(), () -> check(candidate, fixture)))));
    }

    private static void check(Candidate candidate, Fixture fixture) {
        Evaluation evaluation = evaluate(candidate, fixture);
        OUTCOMES.computeIfAbsent(candidate.name(), k -> new LinkedHashMap<>())
                .put(fixture.id(), new String[] {evaluation.verdict.name(), evaluation.detail});
        if (evaluation.verdict == Verdict.UNVERIFIED) {
            abort(evaluation.detail);
        }
        assertThat(evaluation.verdict).as(evaluation.detail).isNotEqualTo(Verdict.FAIL);
    }

    record Evaluation(Verdict verdict, String detail) {}

    static Evaluation evaluate(Candidate candidate, Fixture fixture) {
        if (fixture.unverifiedReason() != null) {
            return new Evaluation(Verdict.UNVERIFIED, fixture.unverifiedReason());
        }
        List<ExpectedRecord> seen = new ArrayList<>();
        RecordObserver observer = fixture.expected().records() == null ? null
                : (line, fields) -> seen.add(new ExpectedRecord(line, List.copyOf(fields)));
        Result actual;
        try (InputStream in = fixture.source().open()) {
            actual = candidate.validate(in, fixture.limits(), observer);
        } catch (IOException e) {
            IOException expected = fixture.expected().operationalFailure();
            if (expected != null && causedBy(e, expected)) {
                return correct(candidate, fixture, "IOException passed through");
            }
            return new Evaluation(Verdict.FAIL, "unexpected IOException: " + e.getMessage());
        } catch (RuntimeException | Error e) {
            return new Evaluation(Verdict.FAIL, "unexpected " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        if (fixture.expected().operationalFailure() != null) {
            return new Evaluation(Verdict.FAIL, "read failure reported as a result: " + actual);
        }
        if (!actual.equals(fixture.expected().result())) {
            return new Evaluation(Verdict.FAIL, "got " + actual);
        }
        if (fixture.expected().records() != null && !seen.equals(fixture.expected().records())) {
            return new Evaluation(Verdict.FAIL, "records " + printable(seen));
        }
        return correct(candidate, fixture, actual.toString());
    }

    private static Evaluation correct(Candidate candidate, Fixture fixture, String detail) {
        boolean libraryOnly = fixture.rules().stream()
                .allMatch(rule -> candidate.enforcement().get(rule) == Enforcement.LIBRARY);
        return new Evaluation(libraryOnly ? Verdict.PASS : Verdict.PASS_WITH_ADAPTER, detail);
    }

    private static boolean causedBy(Throwable thrown, Throwable expected) {
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            if (t == expected) {
                return true;
            }
        }
        return false;
    }

    private static String printable(List<ExpectedRecord> records) {
        return records.toString().replace("\r", "\\r").replace("\n", "\\n").replace("\uFEFF", "\\uFEFF");
    }

    @AfterAll
    static void writeResults() throws IOException {
        List<Fixture> fixtures = Fixtures.all();
        StringBuilder md = new StringBuilder("# Conformance results\n\n");
        md.append("Generated by `mvn verify` in `experiments/csv-parser-conformance`. Java ")
                .append(Runtime.version()).append(".\n\n## Gates\n\n| Candidate | ");
        List<String> groups = List.of("Dialect", "Limits", "Diagnostics");
        md.append(String.join(" | ", groups)).append(" | PASS | PASS_WITH_ADAPTER | FAIL | UNVERIFIED |\n|---|---|---|---|---|---|---|---|\n");
        for (Candidate candidate : CANDIDATES) {
            Map<String, String[]> outcomes = OUTCOMES.getOrDefault(candidate.name(), Map.of());
            Map<Verdict, Integer> counts = new EnumMap<>(Verdict.class);
            md.append("| ").append(candidate.name()).append(' ').append(candidate.version());
            for (String group : groups) {
                long fails = fixtures.stream().filter(f -> f.group().equals(group))
                        .filter(f -> outcomes.containsKey(f.id()) && outcomes.get(f.id())[0].equals("FAIL")).count();
                md.append(" | ").append(fails == 0 ? "passed" : "**failed (" + fails + ")**");
            }
            for (String[] o : outcomes.values()) {
                counts.merge(Verdict.valueOf(o[0]), 1, Integer::sum);
            }
            for (Verdict v : Verdict.values()) {
                md.append(" | ").append(counts.getOrDefault(v, 0));
            }
            md.append(" |\n");
        }
        md.append("\n## Per fixture\n\n| Fixture | Description | Bytes | Expected |");
        for (Candidate candidate : CANDIDATES) {
            md.append(' ').append(candidate.name()).append(" |");
        }
        md.append("\n|---|---|---|---|");
        md.append("---|".repeat(CANDIDATES.size())).append('\n');
        for (Fixture f : fixtures) {
            md.append("| ").append(f.id()).append(" | ").append(cell(f.description())).append(" | ")
                    .append(f.sizeBytes()).append(" | ").append(cell(f.expected().result() == null
                            ? (f.expected().operationalFailure() != null ? "IOException" : "-")
                            : f.expected().toString())).append(" |");
            for (Candidate candidate : CANDIDATES) {
                String[] o = OUTCOMES.getOrDefault(candidate.name(), Map.of()).get(f.id());
                md.append(' ').append(o == null ? "not run" : o[0].equals("FAIL") || o[0].equals("UNVERIFIED")
                        ? "**" + o[0] + "**: " + cell(o[1]) : o[0]).append(" |");
            }
            md.append('\n');
        }
        md.append("\n## Fixture checksums (SHA-256)\n\n");
        for (Fixture f : fixtures) {
            md.append("- `").append(f.id()).append("` ").append(f.sha256()).append('\n');
        }
        Path out = Path.of("target", "results", "conformance.md");
        Files.createDirectories(out.getParent());
        Files.writeString(out, md.toString(), StandardCharsets.UTF_8);
    }

    private static String cell(String text) {
        String s = text.replace("|", "\\|").replace("\r", "\\r").replace("\n", "\\n");
        return s.length() > 160 ? s.substring(0, 157) + "..." : s;
    }
}
