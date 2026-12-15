package io.github.rakshitsharma0402.dataorbit.configuration;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * V1 setting names that v2 renamed (specification 07, section 4). A retired name found at startup
 * stops the application and names its replacement: silently ignoring an old setting could, for
 * example, quietly raise an upload limit that had been lowered.
 */
public final class RetiredSettings {

    /** Every retired V1 name and the v2 setting that replaces it, in a stable order. */
    public static final Map<String, String> RENAMED;

    static {
        Map<String, String> renamed = new LinkedHashMap<>();
        renamed.put("dataorbit.upload.max-bytes", "dataorbit.ingestion.upload.max-bytes");
        for (String limit : new String[] {"max-field-utf16-code-units", "max-record-bytes", "max-columns",
                "max-reported-issues"}) {
            renamed.put("dataorbit.validation." + limit, "dataorbit.formats.csv." + limit);
        }
        renamed.put("dataorbit.classification.hot-max-bytes", "dataorbit.storage.classification.hot-max-bytes");
        renamed.put("dataorbit.classification.warm-max-bytes", "dataorbit.storage.classification.warm-max-bytes");
        renamed.put("dataorbit.maintenance.enabled", "dataorbit.execution.maintenance.enabled");
        renamed.put("dataorbit.maintenance.interval", "dataorbit.execution.maintenance.interval");
        renamed.put("dataorbit.frontend-origin", "dataorbit.web.allowed-origin");
        RENAMED = Collections.unmodifiableMap(renamed);
    }

    private RetiredSettings() {
    }

    /**
     * Fails if any retired name is set.
     *
     * @param isSet whether a setting is present in any source (files, environment, arguments)
     * @throws InvalidStartupSettingException naming the first retired setting found and its replacement
     */
    public static void requireNoneSet(Predicate<String> isSet) {
        Objects.requireNonNull(isSet, "isSet");
        RENAMED.forEach((retired, replacement) -> {
            if (isSet.test(retired)) {
                throw new InvalidStartupSettingException(retired,
                        "is a V1 setting that v2 no longer reads; use " + replacement + " instead");
            }
        });
    }
}
