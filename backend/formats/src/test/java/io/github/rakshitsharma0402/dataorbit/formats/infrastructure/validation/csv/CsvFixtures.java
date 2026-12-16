package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv;

import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.CsvValidationPolicy;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssueCode;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The CSV conformance workbook (handbook chapter 28) as fixtures, carried over from the parser
 * experiment (ADR-0004). Raw bytes live in {@code src/test/resources/csv-conformance/}, each checked
 * against its recorded SHA-256 before use; fixtures too large to commit are generated here.
 *
 * <p>Manifest columns: id, file, sha256, rules, limits, outcome, issues ({@code CODE@line}, {@code ?}
 * for no line), truncated, records ({@code line:f1|f2;…} with escapes {@code \n \r \t \\uXXXX
 * \\UXXXXXXXX}, or {@code -} when not checked), description.
 */
final class CsvFixtures {

    /**
     * A fixture and what the validator must report for it.
     *
     * @param records the expected logical records as {@code line:[f1, f2]}, or {@code null} if not
     *     checked
     */
    record Fixture(
            String id,
            String description,
            Set<String> catalogIds,
            CsvValidationPolicy policy,
            boolean valid,
            List<String> issues,
            boolean truncated,
            List<String> records,
            byte[] bytes) {

        String displayName() {
            return String.join(" ", catalogIds) + " · " + id + " · " + description;
        }
    }

    /** Experiment rule names → verification catalog test IDs (handbook chapter 25). */
    private static final Map<String, String> CATALOG = Map.ofEntries(
            Map.entry("ENCODING", "CSV-ENC-01"),
            Map.entry("BOM", "CSV-BOM-02"),
            Map.entry("HEADER_KEYS", "CSV-HDR-03"),
            Map.entry("QUOTED_FIELDS", "CSV-QUO-05"),
            Map.entry("QUOTE_CLOSING", "CSV-QUO-05"),
            Map.entry("QUOTE_IN_UNQUOTED_FIELD", "CSV-QUO-05"),
            Map.entry("LINE_SEPARATORS", "CSV-LIN-06"),
            Map.entry("LINE_NUMBERS", "CSV-LIN-06"),
            Map.entry("BLANK_LINES", "CSV-LIN-06"),
            Map.entry("FIELD_LIMIT", "CSV-LIM-07"),
            Map.entry("RECORD_LIMIT", "CSV-LIM-08"),
            Map.entry("COLUMN_COUNT", "CSV-COL-09"),
            Map.entry("COLUMN_LIMIT", "CSV-COL-09"),
            Map.entry("ISSUE_BUDGET", "CSV-DIA-10"));

    private static final String DIRECTORY = "/csv-conformance/";

    private CsvFixtures() {}

    static List<Fixture> all() {
        List<Fixture> fixtures = new ArrayList<>(fromManifest());
        fixtures.addAll(generated());
        return fixtures;
    }

    private static List<Fixture> fromManifest() {
        List<Fixture> fixtures = new ArrayList<>();
        String manifest = new String(resource("expected.tsv"), StandardCharsets.UTF_8);
        List<String> lines = manifest.lines().toList();
        for (String line : lines.subList(1, lines.size())) {
            if (line.isBlank()) {
                continue;
            }
            String[] c = line.split("\t", -1);
            byte[] bytes = resource(c[1]);
            if (!sha256(bytes).equals(c[2])) {
                throw new IllegalStateException("fixture " + c[0] + " does not match its recorded SHA-256");
            }
            List<String> issues = c[6].equals("-") ? List.of() : List.of(c[6].split(";"));
            fixtures.add(new Fixture(c[0], c[9], catalogIds(c[3], issues), policy(c[4]), c[5].equals("VALID"),
                    issues, Boolean.parseBoolean(c[7]), records(c[8]), bytes));
        }
        return fixtures;
    }

    /** Boundary fixtures at the handbook defaults, too large to commit. */
    private static List<Fixture> generated() {
        int field = (int) CsvValidationPolicy.DEFAULT_MAX_FIELD_UTF16_CODE_UNITS;
        int record = (int) CsvValidationPolicy.DEFAULT_MAX_RECORD_SOURCE_BYTES;
        String four = ("x".repeat(field) + ",").repeat(4);
        int rest = record - 4 * field - 4;
        String twoByte = "é".repeat(field);
        int restAscii = record - 2 * (2 * field) - 2;
        return List.of(
                generated("LIM-A", "Exactly 1,000,000 UTF-16 units in one field", "CSV-LIM-07",
                        "a\n" + "x".repeat(field) + "\n", null),
                generated("LIM-B", "1,000,001 UTF-16 units in one field", "CSV-LIM-07",
                        "a\n" + "x".repeat(field + 1) + "\n", ValidationIssueCode.FIELD_TOO_LARGE),
                generated("LIM-C", "Exactly 4,194,304 source bytes in one record", "CSV-LIM-08",
                        "a,b,c,d,e\n" + four + "x".repeat(rest) + "\n", null),
                generated("LIM-D", "4,194,305 source bytes in one record", "CSV-LIM-08",
                        "a,b,c,d,e\n" + four + "x".repeat(rest + 1) + "\n", ValidationIssueCode.RECORD_TOO_LARGE),
                generated("LIM-C2", "4,194,304 source bytes but 2,194,304 UTF-16 units: bytes, not chars", "CSV-LIM-08",
                        "a,b,c\n" + twoByte + "," + twoByte + "," + "x".repeat(restAscii) + "\n", null),
                generated("LIM-D2", "One more source byte with two-byte characters", "CSV-LIM-08",
                        "a,b,c\n" + twoByte + "," + twoByte + "," + "x".repeat(restAscii + 1) + "\n",
                        ValidationIssueCode.RECORD_TOO_LARGE));
    }

    private static Fixture generated(String id, String description, String catalogId, String text, ValidationIssueCode error) {
        return new Fixture(id, description, Set.of(catalogId), CsvValidationPolicy.DEFAULTS, error == null,
                error == null ? List.of() : List.of(error + "@2"), false, null, text.getBytes(StandardCharsets.UTF_8));
    }

    private static Set<String> catalogIds(String rules, List<String> issues) {
        Set<String> ids = new LinkedHashSet<>();
        for (String rule : rules.split(",")) {
            String id = CATALOG.get(rule);
            if (id == null) {
                throw new IllegalStateException("no catalog ID for rule " + rule);
            }
            ids.add(id);
        }
        if (issues.contains("NO_DATA_RECORDS@?")) {
            ids.add("CSV-HDR-04");
        }
        return ids;
    }

    private static CsvValidationPolicy policy(String spec) {
        long field = CsvValidationPolicy.DEFAULT_MAX_FIELD_UTF16_CODE_UNITS;
        long record = CsvValidationPolicy.DEFAULT_MAX_RECORD_SOURCE_BYTES;
        int columns = CsvValidationPolicy.DEFAULT_MAX_COLUMNS;
        int issues = CsvValidationPolicy.DEFAULT_MAX_REPORTED_ISSUES;
        if (!spec.equals("default")) {
            for (String part : spec.split(";")) {
                String[] kv = part.split("=");
                int value = Integer.parseInt(kv[1]);
                switch (kv[0]) {
                    case "field" -> field = value;
                    case "record" -> record = value;
                    case "columns" -> columns = value;
                    case "issues" -> issues = value;
                    default -> throw new IllegalArgumentException("unknown limit " + kv[0]);
                }
            }
        }
        return new CsvValidationPolicy(field, record, columns, issues);
    }

    static List<String> records(String text) {
        if (text.equals("-")) {
            return null;
        }
        List<String> records = new ArrayList<>();
        for (String item : text.split(";")) {
            int colon = item.indexOf(':');
            List<String> fields = Arrays.stream(item.substring(colon + 1).split("\\|", -1))
                    .map(CsvFixtures::unescape)
                    .toList();
            records.add(item.substring(0, colon) + ":" + fields);
        }
        return records;
    }

    private static String unescape(String text) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != '\\' || i + 1 >= text.length()) {
                out.append(c);
                continue;
            }
            char next = text.charAt(++i);
            switch (next) {
                case 'n' -> out.append('\n');
                case 'r' -> out.append('\r');
                case 't' -> out.append('\t');
                case 'u' -> {
                    out.append((char) Integer.parseInt(text.substring(i + 1, i + 5), 16));
                    i += 4;
                }
                case 'U' -> {
                    out.appendCodePoint(Integer.parseInt(text.substring(i + 1, i + 9), 16));
                    i += 8;
                }
                default -> out.append(next);
            }
        }
        return out.toString();
    }

    private static byte[] resource(String name) {
        try (InputStream in = CsvFixtures.class.getResourceAsStream(DIRECTORY + name)) {
            if (in == null) {
                throw new IllegalStateException("missing fixture " + name);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
