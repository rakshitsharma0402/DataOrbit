package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv;

import java.text.Normalizer;
import java.util.Locale;

/** Header comparison keys (handbook chapter 08). The header bytes themselves are never rewritten. */
final class HeaderKeys {

    private HeaderKeys() {}

    /**
     * {@code strip()} → NFC → {@code toLowerCase(Locale.ROOT)} → NFC. Catches case and canonically
     * equivalent sequences; no compatibility folding (NFKC), accent removal or confusable matching.
     * An empty key means an empty header name.
     */
    static String comparisonKey(String name) {
        String key = Normalizer.normalize(name.strip(), Normalizer.Form.NFC);
        return Normalizer.normalize(key.toLowerCase(Locale.ROOT), Normalizer.Form.NFC);
    }
}
