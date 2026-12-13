package io.github.rakshitsharma0402.dataorbit.quality.domain;

/**
 * A character sequence that stops a regular expression whose matching reads far more characters than
 * the value holds, so a costly pattern (catastrophic backtracking) cannot stall an ingestion job: the
 * rule is reported as not evaluable instead.
 */
final class BudgetedText implements CharSequence {

    private final String text;
    private final long[] budget;

    private BudgetedText(String text, long[] budget) {
        this.text = text;
        this.budget = budget;
    }

    /** A sequence over {@code text} that allows about 10,000 plus 100 reads per character. */
    static BudgetedText of(String text) {
        return new BudgetedText(text, new long[] {10_000L + 100L * text.length()});
    }

    @Override
    public char charAt(int index) {
        if (--budget[0] < 0) {
            throw new TooCostly();
        }
        return text.charAt(index);
    }

    @Override
    public int length() {
        return text.length();
    }

    @Override
    public CharSequence subSequence(int start, int end) {
        return new BudgetedText(text.substring(start, end), budget);
    }

    @Override
    public String toString() {
        return text;
    }

    /** Thrown when matching exceeds the budget. */
    static final class TooCostly extends RuntimeException {
        private static final long serialVersionUID = 1L;

        TooCostly() {
            super("pattern too costly", null, false, false);
        }
    }
}
