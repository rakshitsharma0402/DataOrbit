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
            BigDecimal number = slot.number();
            if (number == null) {
                numeric = false;
                numberMin = null;
                numberMax = null;
            } else {
                numberMin = numberMin == null || number.compareTo(numberMin) < 0 ? number : numberMin;
                numberMax = numberMax == null || number.compareTo(numberMax) > 0 ? number : numberMax;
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

    ColumnProfile finish(long rowCount) {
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
