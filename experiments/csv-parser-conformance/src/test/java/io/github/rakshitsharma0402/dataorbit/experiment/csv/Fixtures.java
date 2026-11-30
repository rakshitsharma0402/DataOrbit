package io.github.rakshitsharma0402.dataorbit.experiment.csv;

import io.github.rakshitsharma0402.dataorbit.experiment.csv.Fixture.Expected;
import io.github.rakshitsharma0402.dataorbit.experiment.csv.Fixture.ExpectedRecord;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Loads fixtures/expected.tsv (verifying every file's SHA-256) and builds the generated fixtures. */
final class Fixtures {

    static final Path DIRECTORY = Path.of("fixtures");

    private Fixtures() {}

    static List<Fixture> all() {
        List<Fixture> fixtures = new ArrayList<>(fromManifest());
        fixtures.addAll(generated());
        return fixtures;
    }

    private static List<Fixture> fromManifest() {
        try {
            List<String> lines = Files.readAllLines(DIRECTORY.resolve("expected.tsv"), StandardCharsets.UTF_8);
            List<Fixture> fixtures = new ArrayList<>();
            for (String line : lines.subList(1, lines.size())) {
                if (line.isBlank()) {
                    continue;
                }
                String[] c = line.split("\t", -1);
                byte[] bytes = Files.readAllBytes(DIRECTORY.resolve(c[1]));
                String sha = sha256(bytes);
                if (!sha.equals(c[2])) {
                    throw new IllegalStateException("fixture " + c[0] + " does not match its recorded SHA-256");
                }
                Result result = new Result(c[5].equals("VALID"), parseIssues(c[6]), Boolean.parseBoolean(c[7]));
                fixtures.add(new Fixture(c[0], c[9], parseRules(c[3]), Limits.parse(c[4]),
                        new Expected(result, parseRecords(c[8]), null),
                        () -> new ByteArrayInputStream(bytes), sha, bytes.length, null));
            }
            return fixtures;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Workbook fixtures too large to commit, and those that need an injected fault. */
    private static List<Fixture> generated() {
        List<Fixture> fixtures = new ArrayList<>();
        int field = Limits.DEFAULT_MAX_FIELD_UTF16_UNITS;
        int record = Limits.DEFAULT_MAX_RECORD_SOURCE_BYTES;
        fixtures.add(generated("LIM-A", "Exactly 1,000,000 UTF-16 units in one field",
                Set.of(Rule.FIELD_LIMIT), "a\n" + "x".repeat(field) + "\n", valid()));
        fixtures.add(generated("LIM-B", "1,000,001 UTF-16 units in one field (CSV-LIM-07)",
                Set.of(Rule.FIELD_LIMIT), "a\n" + "x".repeat(field + 1) + "\n", invalid(Code.FIELD_TOO_LARGE, 2)));
        String four = ("x".repeat(field) + ",").repeat(4);
        int rest = record - 4 * field - 4;
        fixtures.add(generated("LIM-C", "Exactly 4,194,304 source bytes in one record",
                Set.of(Rule.RECORD_LIMIT), "a,b,c,d,e\n" + four + "x".repeat(rest) + "\n", valid()));
        fixtures.add(generated("LIM-D", "4,194,305 source bytes in one record (CSV-LIM-08)",
                Set.of(Rule.RECORD_LIMIT), "a,b,c,d,e\n" + four + "x".repeat(rest + 1) + "\n",
                invalid(Code.RECORD_TOO_LARGE, 2)));
        String twoByte = "\u00e9".repeat(field);
        int restAscii = record - 2 * (2 * field) - 2;
        fixtures.add(generated("LIM-C2", "4,194,304 source bytes but only 2,194,304 UTF-16 units: bytes, not chars",
                Set.of(Rule.RECORD_LIMIT), "a,b,c\n" + twoByte + "," + twoByte + "," + "x".repeat(restAscii) + "\n",
                valid()));
        fixtures.add(generated("LIM-D2", "One more source byte with two-byte characters",
                Set.of(Rule.RECORD_LIMIT), "a,b,c\n" + twoByte + "," + twoByte + "," + "x".repeat(restAscii + 1) + "\n",
                invalid(Code.RECORD_TOO_LARGE, 2)));

        IOException disk = new IOException("injected storage read failure");
        byte[] head = "a,b\n1,2\n".repeat(20_000).getBytes(StandardCharsets.US_ASCII);
        fixtures.add(new Fixture("DIA-D", "Storage read fails part-way: operational exception, not an INVALID report",
                Set.of(Rule.READ_FAILURE), Limits.DEFAULTS, new Expected(null, null, disk),
                () -> new FailingStream(head, disk), sha256(head) + " (then fails)", head.length, null));
        fixtures.add(new Fixture("DIA-A", "100 warning candidates followed by a real error",
                Set.of(Rule.ISSUE_BUDGET), Limits.DEFAULTS, new Expected(null, null, null),
                () -> InputStream.nullInputStream(), "-", 0,
                "Cannot be constructed: NO_DATA_RECORDS is the only warning code and it excludes any later "
                        + "data-record error, so no file has warnings before an error. Error priority is still "
                        + "implemented in Validation and should be unit-tested in #29/#30."));
        return fixtures;
    }

    private static Fixture generated(String id, String description, Set<Rule> rules, String text, Expected expected) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        return new Fixture(id, description, rules, Limits.DEFAULTS, expected,
                () -> new ByteArrayInputStream(bytes), sha256(bytes), bytes.length, null);
    }

    private static Expected valid() {
        return new Expected(new Result(true, List.of(), false), null, null);
    }

    private static Expected invalid(Code code, long line) {
        return new Expected(new Result(false, List.of(new Issue(code, line)), false), null, null);
    }

    private static Set<Rule> parseRules(String text) {
        return Arrays.stream(text.split(",")).map(Rule::valueOf)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(Rule.class)));
    }

    private static List<Issue> parseIssues(String text) {
        if (text.equals("-")) {
            return List.of();
        }
        List<Issue> issues = new ArrayList<>();
        for (String item : text.split(";")) {
            String[] parts = item.split("@");
            issues.add(new Issue(Code.valueOf(parts[0]), parts[1].equals("?") ? null : Long.parseLong(parts[1])));
        }
        return issues;
    }

    private static List<ExpectedRecord> parseRecords(String text) {
        if (text.equals("-")) {
            return null;
        }
        List<ExpectedRecord> records = new ArrayList<>();
        for (String item : text.split(";")) {
            int colon = item.indexOf(':');
            List<String> fields = Arrays.stream(item.substring(colon + 1).split("\\|", -1))
                    .map(Fixtures::unescape).toList();
            records.add(new ExpectedRecord(Long.parseLong(item.substring(0, colon)), fields));
        }
        return records;
    }

    /** Escapes in expected.tsv: \n \r \t \\uXXXX \\UXXXXXXXX. */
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

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Hands out {@code head}, then fails every read, like a storage device error. */
    static final class FailingStream extends InputStream {
        private final ByteArrayInputStream head;
        private final IOException failure;
        boolean closed;

        FailingStream(byte[] head, IOException failure) {
            this.head = new ByteArrayInputStream(head);
            this.failure = failure;
        }

        @Override
        public int read() throws IOException {
            int b = head.read();
            if (b == -1) {
                throw failure;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = head.read(b, off, len);
            if (n == -1) {
                throw failure;
            }
            return n;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        in.transferTo(out);
        return out.toByteArray();
    }
}
