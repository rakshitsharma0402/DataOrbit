package io.github.rakshitsharma0402.dataorbit.pipelines.api;

import java.util.Objects;

/**
 * The text of a definition to publish.
 *
 * @param format the text format
 * @param text   the definition, at most 256 KiB
 * @param draft  store the version without making it active; only a draft may be invalid
 */
public record NewDefinition(SourceFormat format, String text, boolean draft) {

    public NewDefinition {
        Objects.requireNonNull(format, "format");
        Objects.requireNonNull(text, "text");
    }
}
