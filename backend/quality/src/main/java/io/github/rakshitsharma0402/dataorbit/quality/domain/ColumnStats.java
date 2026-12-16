package io.github.rakshitsharma0402.dataorbit.quality.domain;

import io.github.rakshitsharma0402.dataorbit.quality.api.ColumnProfile;
import java.math.BigDecimal;

/** The running profile of one column: non-empty count, numeric and text extremes. Bounded memory. */
final class ColumnStats {

    /** Text extremes are compared and kept by their first 256 characters (code points). */
    static final int TEXT_LIMIT = 256;

    private final String name;
    private long nonEmpty;
    private boolean numeric = true;
    // Extremes while every value so far was a plain decimal (FieldSlot.isPlain): compared without
    // allocation. Once another number arrives they move to numberMin and numberMax.
    private boolean plainExtremes;
    private long minUnscaled;
    private int minScale;
    private long maxUnscaled;
    private int maxScale;
    private BigDecimal numberMin;
    private BigDecimal numberMax;
    private String textMin;
    private String textMax;

    ColumnStats(String name) {
        this.name = name;
    }

    void accept(FieldSlot slot) {
        if (slot.isEmpty()) {
            return;
        }
        nonEmpty++;
        if (numeric) {
            if (slot.isPlain() && (plainExtremes || numberMin == null)) {
                acceptPlain(slot.unscaled(), slot.scale());
            } else {
                acceptNumber(slot.number());
            }
        }
        String text = slot.text();
        // Compare the cut text only when it can change an extreme: most values cannot.
        if (textMin == null || text.compareTo(textMin) < 0) {
            textMin = cut(text);
        }
        if (textMax == null || text.compareTo(textMax) > 0) {
            textMax = cut(text);
        }
    }

    private void acceptPlain(long unscaled, int scale) {
        if (!plainExtremes) {
            plainExtremes = true;
            minUnscaled = maxUnscaled = unscaled;
            minScale = maxScale = scale;
            return;
        }
        if (compare(unscaled, scale, minUnscaled, minScale) < 0) {
            minUnscaled = unscaled;
            minScale = scale;
        }
        if (compare(unscaled, scale, maxUnscaled, maxScale) > 0) {
            maxUnscaled = unscaled;
            maxScale = scale;
        }
    }

    private void acceptNumber(BigDecimal number) {
        if (number == null) {
            numeric = false;
            plainExtremes = false;
            numberMin = null;
            numberMax = null;
            return;
        }
        if (plainExtremes) {
            plainExtremes = false;
            numberMin = BigDecimal.valueOf(minUnscaled, minScale);
            numberMax = BigDecimal.valueOf(maxUnscaled, maxScale);
        }
        numberMin = numberMin == null || number.compareTo(numberMin) < 0 ? number : numberMin;
        numberMax = numberMax == null || number.compareTo(numberMax) > 0 ? number : numberMax;
    }

    private static final long[] POWERS_OF_TEN = {
        1L, 10L, 100L, 1_000L, 10_000L, 100_000L, 1_000_000L, 10_000_000L, 100_000_000L, 1_000_000_000L,
        10_000_000_000L, 100_000_000_000L, 1_000_000_000_000L, 10_000_000_000_000L, 100_000_000_000_000L,
        1_000_000_000_000_000L, 10_000_000_000_000_000L, 100_000_000_000_000_000L, 1_000_000_000_000_000_000L};

    /** Compares two plain decimals (at most 18 digits, scale 0 to 18) exactly, like BigDecimal.compareTo. */
    static int compare(long unscaledA, int scaleA, long unscaledB, int scaleB) {
        if (scaleA == scaleB) {
            return Long.compare(unscaledA, unscaledB);
        }
        try {
            if (scaleA < scaleB) {
                return Long.compare(Math.multiplyExact(unscaledA, POWERS_OF_TEN[scaleB - scaleA]), unscaledB);
            }
            return Long.compare(unscaledA, Math.multiplyExact(unscaledB, POWERS_OF_TEN[scaleA - scaleB]));
        } catch (ArithmeticException overflow) {
            return BigDecimal.valueOf(unscaledA, scaleA).compareTo(BigDecimal.valueOf(unscaledB, scaleB));
        }
    }

    ColumnProfile finish(long rowCount) {
        if (plainExtremes) {
            numberMin = BigDecimal.valueOf(minUnscaled, minScale);
            numberMax = BigDecimal.valueOf(maxUnscaled, maxScale);
        }
        boolean isNumeric = numeric && nonEmpty > 0;
        String min = isNumeric ? cut(numberMin.toPlainString()) : textMin;
        String max = isNumeric ? cut(numberMax.toPlainString()) : textMax;
        return new ColumnProfile(cut(name), rowCount - nonEmpty, isNumeric, min, max);
    }

    static String cut(String text) {
        if (text.length() <= TEXT_LIMIT) {
            return text;
        }
        int end = text.offsetByCodePoints(0, Math.min(TEXT_LIMIT, text.codePointCount(0, text.length())));
        return text.substring(0, end);
    }
}
