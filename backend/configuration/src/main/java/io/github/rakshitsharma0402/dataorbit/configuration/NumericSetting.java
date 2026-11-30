package io.github.rakshitsharma0402.dataorbit.configuration;

/** Checks for numeric startup settings. Messages name the setting and the rule, never the value. */
final class NumericSetting {

    private NumericSetting() {}

    static void requirePositive(String setting, Number value) {
        requirePresent(setting, value);
        if (value.longValue() <= 0) {
            throw new InvalidStartupSettingException(setting, "must be positive");
        }
    }

    static void requireNotNegative(String setting, Number value) {
        requirePresent(setting, value);
        if (value.longValue() < 0) {
            throw new InvalidStartupSettingException(setting, "must not be negative");
        }
    }

    private static void requirePresent(String setting, Number value) {
        if (value == null) {
            throw new InvalidStartupSettingException(setting, "is required");
        }
    }
}
