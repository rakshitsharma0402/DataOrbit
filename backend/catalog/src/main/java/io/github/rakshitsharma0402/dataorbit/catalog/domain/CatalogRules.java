package io.github.rakshitsharma0402.dataorbit.catalog.domain;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.regex.Pattern;

import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;

/** The catalog's input rules (specification 03, section 3.2), checked before any SQL runs. */
public final class CatalogRules {

    public static final int MAX_NAME = 200;
    public static final int MAX_DESCRIPTION = 4000;
    public static final int MAX_TAGS = 50;
    public static final int MAX_SEARCH_TEXT = 200;
    private static final Pattern TAG = Pattern.compile("[a-z0-9][a-z0-9_.-]{0,62}");
    private static final Pattern UNSAFE_FILENAME = Pattern.compile("[^A-Za-z0-9._-]+");
    private static final int MAX_FILENAME_STEM = 100;

    private CatalogRules() {
    }

    /** A trimmed name of 1 to 200 characters without control characters. */
    public static String name(String name) {
        String trimmed = name == null ? "" : name.strip();
        if (trimmed.isEmpty()) {
            throw InvalidRequestException.field("name", "REQUIRED", "name is required.");
        }
        if (trimmed.codePointCount(0, trimmed.length()) > MAX_NAME) {
            throw InvalidRequestException.field("name", "TOO_LONG", "name must have at most " + MAX_NAME + " characters.");
        }
        if (trimmed.chars().anyMatch(Character::isISOControl)) {
            throw InvalidRequestException.field("name", "INVALID", "name must not contain control characters.");
        }
        return trimmed;
    }

    /** A description of at most 4,000 characters; blank becomes {@code null}. */
    public static String description(String description) {
        if (description == null || description.isBlank()) {
            return null;
        }
        String trimmed = description.strip();
        if (trimmed.codePointCount(0, trimmed.length()) > MAX_DESCRIPTION) {
            throw InvalidRequestException.field("description", "TOO_LONG",
                    "description must have at most " + MAX_DESCRIPTION + " characters.");
        }
        return trimmed;
    }

    /** Valid, de-duplicated, sorted tag names. */
    public static List<String> tags(List<String> tags) {
        TreeSet<String> unique = new TreeSet<>();
        List<FieldError> errors = new ArrayList<>();
        for (int i = 0; i < tags.size(); i++) {
            String tag = tags.get(i);
            if (tag == null || !TAG.matcher(tag).matches()) {
                errors.add(new FieldError("tags/" + i, "INVALID",
                        "A tag is a lowercase letter or digit followed by up to 62 lowercase letters, digits, '_', '.' or '-'."));
            } else {
                unique.add(tag);
            }
        }
        if (!errors.isEmpty()) {
            throw new InvalidRequestException(errors.getFirst().message(), errors);
        }
        if (unique.size() > MAX_TAGS) {
            throw InvalidRequestException.field("tags", "TOO_MANY", "An asset can have at most " + MAX_TAGS + " tags.");
        }
        return List.copyOf(unique);
    }

    /** A single tag name used as a filter. */
    public static String tagFilter(String tag) {
        if (tag == null || !TAG.matcher(tag).matches()) {
            throw InvalidRequestException.field("tag", "INVALID", "tag is not a valid tag name.");
        }
        return tag;
    }

    /** Search text, trimmed; blank becomes {@code null}. */
    public static String searchText(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.strip();
        if (trimmed.length() > MAX_SEARCH_TEXT) {
            throw InvalidRequestException.field("q", "TOO_LONG", "q must have at most " + MAX_SEARCH_TEXT + " characters.");
        }
        return trimmed;
    }

    /** Escapes {@code %}, {@code _} and {@code \} for a {@code LIKE ... ESCAPE '\'} pattern. */
    public static String likeContains(String text) {
        String escaped = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }

    /**
     * A safe attachment filename for a version download: the asset name reduced to ASCII letters,
     * digits, {@code .}, {@code _} and {@code -}, then {@code -v<n>.<format>}. The name never reaches a
     * storage key; this is only the download's suggested name.
     */
    public static String downloadFilename(String assetName, int versionNumber, String formatId) {
        String ascii = Normalizer.normalize(assetName, Normalizer.Form.NFKD).replaceAll("\\p{M}+", "");
        String stem = UNSAFE_FILENAME.matcher(ascii).replaceAll("-").replaceAll("^[.-]+|[.-]+$", "");
        if (stem.isEmpty()) {
            stem = "asset";
        }
        if (stem.length() > MAX_FILENAME_STEM) {
            stem = stem.substring(0, MAX_FILENAME_STEM);
        }
        return stem + "-v" + versionNumber + "." + formatId.toLowerCase(Locale.ROOT);
    }
}
