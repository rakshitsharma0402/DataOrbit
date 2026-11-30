package io.github.rakshitsharma0402.dataorbit.experiment.csv;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Shared adapter layer, identical for both candidates: the DataOrbit rules no CSV parser provides
 * (handbook chapter 08). Header comparison keys, column-count consistency, the bounded issue collector
 * with error priority, EMPTY_FILE and NO_DATA_RECORDS.
 *
 * <p>Issue budget: when it is full, an ERROR displaces a WARNING; any other further issue sets
 * {@code truncated} and stops scanning. Fatal conditions (encoding, syntax, size) stop immediately.
 */
public final class Validation {

    private final Limits limits;
    private final RecordObserver observer;
    private final List<Issue> issues = new ArrayList<>();
    private boolean truncated;
    private boolean stopped;
    private List<String> header;
    private int headerCount = -1;
    private boolean headerValid;
    private long dataRecords;

    public Validation(Limits limits, RecordObserver observer) {
        this.limits = limits;
        this.observer = observer;
    }

    /** Whether the next non-blank record is the header, whose field values are needed. */
    public boolean awaitingHeader() {
        return headerCount < 0;
    }

    public boolean wantsFields() {
        return awaitingHeader() || observer != null;
    }

    /**
     * Accepts one parsed record. Blank records (ignorable physical lines) are skipped.
     *
     * @return whether scanning should continue
     */
    public boolean record(long line, int fieldCount, boolean blank, List<String> fields) {
        if (blank) {
            return !stopped;
        }
        if (observer != null) {
            observer.record(line, fields);
        }
        if (awaitingHeader()) {
            header = fields;
            headerCount = fieldCount;
            int before = issues.size();
            Set<String> seen = new HashSet<>();
            for (String name : fields) {
                String key = comparisonKey(name);
                if (key.isEmpty()) {
                    add(new Issue(Code.EMPTY_HEADER, line));
                } else if (!seen.add(key)) {
                    add(new Issue(Code.DUPLICATE_HEADER, line));
                }
            }
            headerValid = issues.size() == before && !truncated;
            return !stopped;
        }
        dataRecords++;
        if (fieldCount != headerCount) {
            add(new Issue(Code.INCONSISTENT_COLUMNS, line));
        }
        return !stopped;
    }

    /** A fatal encoding, syntax or size condition: recorded, and scanning stops. */
    public void fatal(Code code, Long line) {
        add(new Issue(code, line));
        stopped = true;
    }

    public boolean stopped() {
        return stopped;
    }

    public Result finish() {
        boolean hasError = issues.stream().anyMatch(i -> i.code().isError());
        if (header == null && !hasError) {
            add(new Issue(Code.EMPTY_FILE, null));
        } else if (header != null && dataRecords == 0 && headerValid && !hasError) {
            add(new Issue(Code.NO_DATA_RECORDS, null));
        }
        boolean valid = issues.stream().noneMatch(i -> i.code().isError());
        return new Result(valid, issues, truncated);
    }

    private void add(Issue issue) {
        if (issues.size() < limits.maxIssues()) {
            issues.add(issue);
            return;
        }
        if (issue.code().isError()) {
            for (int i = 0; i < issues.size(); i++) {
                if (!issues.get(i).code().isError()) {
                    issues.set(i, issue);
                    truncated = true;
                    return;
                }
            }
        }
        truncated = true;
        stopped = true;
    }

    /** strip → NFC → lower-case (ROOT) → NFC (handbook chapter 08). */
    static String comparisonKey(String name) {
        String key = Normalizer.normalize(name.strip(), Normalizer.Form.NFC);
        return Normalizer.normalize(key.toLowerCase(Locale.ROOT), Normalizer.Form.NFC);
    }

    /** UTF-8 length of decoded text; valid only for text decoded from valid UTF-8 (no lone surrogates). */
    static long utf8Length(char[] chars, int offset, int length) {
        long bytes = 0;
        for (int i = offset; i < offset + length; i++) {
            char c = chars[i];
            if (c < 0x80) {
                bytes += 1;
            } else if (c < 0x800) {
                bytes += 2;
            } else if (Character.isHighSurrogate(c)) {
                bytes += 4;
                i++;
            } else {
                bytes += 3;
            }
        }
        return bytes;
    }

    /** Whether text is empty or only horizontal whitespace (an ignorable physical line). */
    static boolean isHorizontalWhitespace(char[] chars, int offset, int length) {
        for (int i = offset; i < offset + length; i++) {
            if (chars[i] != ' ' && chars[i] != '\t') {
                return false;
            }
        }
        return true;
    }
}
