package io.github.rakshitsharma0402.dataorbit.configuration;

/** Checks for numeric startup settings. Messages name the setting and the rule, never the value. */
public final class NumericSetting {

    private NumericSetting() {}

    public static void requirePositive(String setting, Number value) {
        requirePresent(setting, value);
        if (value.longValue() <= 0) {
            throw new InvalidStartupSettingException(setting, "must be positive");
        }
    }

    public static void requireNotNegative(String setting, Number value) {
        requirePresent(setting, value);
        if (value.longValue() < 0) {
            throw new InvalidStartupSettingException(setting, "must not be negative");
        }
    }

    /** The value must be present and at least {@code minimum}. */
    public static void requireAtLeast(String setting, Number value, long minimum) {
        requirePresent(setting, value);
        if (value.longValue() < minimum) {
            throw new InvalidStartupSettingException(setting, "must be at least " + minimum);
        }
    }

    /** The duration must be present and longer than zero. */
    public static void requirePositive(String setting, java.time.Duration value) {
        if (value == null) {
            throw new InvalidStartupSettingException(setting, "is required");
        }
        if (value.isNegative() || value.isZero()) {
            throw new InvalidStartupSettingException(setting, "must be longer than zero");
        }
    }

    private static void requirePresent(String setting, Number value) {
        if (value == null) {
            throw new InvalidStartupSettingException(setting, "is required");
        }
    }
}
