package io.github.rakshitsharma0402.dataorbit.pipelines.api;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A request to run a pipeline.
 *
 * @param versionNumber the version to run, or null for the active version
 * @param parameters    parameter values by name: strings, numbers or booleans (dates and timestamps as
 *                      ISO-8601 text); declared defaults fill the rest
 */
public record RunRequest(Integer versionNumber, Map<String, Object> parameters) {

    public RunRequest {
        parameters = parameters == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(parameters));
    }
}
