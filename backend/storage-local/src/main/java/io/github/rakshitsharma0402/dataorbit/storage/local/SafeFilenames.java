package io.github.rakshitsharma0402.dataorbit.storage.local;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;

/**
 * Turns the user's filename into a safe display and download name (handbook chapters 10 and 17).
 *
 * <p>The result is metadata only: it is stored in PostgreSQL and used for download headers, but it is
 * never part of an object key. The rules:
 *
 * <ol>
 *   <li>keep only the last path segment, splitting on {@code /} and {@code \};
 *   <li>normalize to Unicode NFC;
 *   <li>drop control characters and invisible format characters (such as right-to-left overrides);
 *   <li>replace {@code < > : " | ? *} with {@code _};
 *   <li>trim whitespace and dots from both ends;
 *   <li>cut to at most {@value #MAX_UTF8_BYTES} UTF-8 bytes, never inside a character;
 *   <li>use {@value #FALLBACK} if nothing is left.
 * </ol>
 */
final class SafeFilenames {

    /** Longest safe filename, in UTF-8 bytes: the common filesystem limit for one name. */
    static final int MAX_UTF8_BYTES = 255;

    /** Used when the original name has nothing safe left in it. */
    static final String FALLBACK = "upload.csv";

    private static final String RESERVED = "<>:\"|?*";

    private SafeFilenames() {}

    static String sanitize(String originalFilename) {
        if (originalFilename == null) {
            return FALLBACK;
        }
        String name = originalFilename.substring(
                Math.max(originalFilename.lastIndexOf('/'), originalFilename.lastIndexOf('\\')) + 1);
        name = Normalizer.normalize(name, Normalizer.Form.NFC);

        StringBuilder safe = new StringBuilder(name.length());
        name.codePoints().forEach(cp -> {
            if (Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT) {
                return;
            }
            safe.appendCodePoint(RESERVED.indexOf(cp) >= 0 ? '_' : cp);
        });

        String result = trim(truncateToUtf8Bytes(trim(safe.toString()), MAX_UTF8_BYTES));
        return result.isEmpty() ? FALLBACK : result;
    }

    private static String trim(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && isTrimmed(value.charAt(start))) {
            start++;
        }
        while (end > start && isTrimmed(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end);
    }

    private static boolean isTrimmed(char c) {
        return c == '.' || Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    private static String truncateToUtf8Bytes(String value, int maxBytes) {
        if (value.getBytes(StandardCharsets.UTF_8).length <= maxBytes) {
            return value;
        }
        StringBuilder out = new StringBuilder();
        int bytes = 0;
        for (int i = 0; i < value.length(); ) {
            int cp = value.codePointAt(i);
            int size = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8).length;
            if (bytes + size > maxBytes) {
                break;
            }
            out.appendCodePoint(cp);
            bytes += size;
            i += Character.charCount(cp);
        }
        return out.toString();
    }
}
