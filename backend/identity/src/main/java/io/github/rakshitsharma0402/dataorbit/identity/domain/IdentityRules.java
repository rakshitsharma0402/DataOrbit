package io.github.rakshitsharma0402.dataorbit.identity.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;

/** Validation of usernames, display names, passwords and workspace slugs and names. */
public final class IdentityRules {

    public static final int MIN_PASSWORD_LENGTH = 12;
    public static final int MAX_PASSWORD_LENGTH = 1024;

    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._@-]{0,63}");
    private static final Pattern SLUG = Pattern.compile("[a-z0-9][a-z0-9-]{0,62}");
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");

    private IdentityRules() {
    }

    /** The key usernames are compared by: lower case. */
    public static String usernameKey(String username) {
        return username.toLowerCase(Locale.ROOT);
    }

    public static void checkNewAccount(String username, String displayName, String password) {
        List<FieldError> errors = new ArrayList<>();
        if (username == null || !USERNAME.matcher(username).matches()) {
            errors.add(new FieldError("username", "INVALID",
                    "Use 1 to 64 letters, digits, '.', '_', '@' or '-', starting with a letter or digit."));
        }
        checkName("displayName", displayName, errors);
        checkPassword("password", password, errors);
        throwIfAny(errors);
    }

    public static void checkNewPassword(String field, String password) {
        List<FieldError> errors = new ArrayList<>();
        checkPassword(field, password, errors);
        throwIfAny(errors);
    }

    public static void checkWorkspace(String slug, String name) {
        List<FieldError> errors = new ArrayList<>();
        if (slug == null || !SLUG.matcher(slug).matches()) {
            errors.add(new FieldError("slug", "INVALID",
                    "Use 1 to 63 lower-case letters, digits or '-', starting with a letter or digit."));
        }
        checkName("name", name, errors);
        throwIfAny(errors);
    }

    private static void checkName(String field, String value, List<FieldError> errors) {
        if (value == null || value.isBlank() || value.codePointCount(0, value.length()) > 200) {
            errors.add(new FieldError(field, "INVALID", "Use 1 to 200 characters."));
        } else if (CONTROL.matcher(value).find()) {
            errors.add(new FieldError(field, "INVALID", "Control characters are not allowed."));
        }
    }

    private static void checkPassword(String field, String password, List<FieldError> errors) {
        if (password == null || password.length() < MIN_PASSWORD_LENGTH || password.length() > MAX_PASSWORD_LENGTH) {
            errors.add(new FieldError(field, "INVALID",
                    "Use " + MIN_PASSWORD_LENGTH + " to " + MAX_PASSWORD_LENGTH + " characters."));
        }
    }

    private static void throwIfAny(List<FieldError> errors) {
        if (!errors.isEmpty()) {
            throw new InvalidRequestException("Some fields are invalid.", errors);
        }
    }
}
