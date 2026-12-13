package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;

/** Shared checks of query parameters (specification 05, section 2.4). */
final class Params {

    private Params() {
    }

    /** Rejects query parameters the endpoint does not know. */
    static void rejectUnknown(HttpServletRequest request, Set<String> allowed) {
        for (String name : request.getParameterMap().keySet()) {
            if (!allowed.contains(name)) {
                throw InvalidRequestException.field(name, "UNKNOWN", "Unknown query parameter " + safe(name) + ".");
            }
        }
    }

    /** Parses an enum value or rejects the parameter. */
    static <E extends Enum<E>> E enumValue(String name, String value, Class<E> type) {
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException e) {
            throw InvalidRequestException.field(name, "INVALID", name + " has an unknown value.");
        }
    }

    /** An optional RFC 3339 instant parameter such as {@code createdFrom}. */
    static java.time.Instant instant(String name, String value) {
        if (value == null) {
            return null;
        }
        try {
            return java.time.Instant.parse(value);
        } catch (java.time.format.DateTimeParseException e) {
            throw InvalidRequestException.field(name, "INVALID", safe(name) + " must be an RFC 3339 instant in UTC.");
        }
    }

    private static String safe(String name) {
        String cleaned = name.replaceAll("[^A-Za-z0-9_.-]", "");
        return cleaned.length() > 40 ? cleaned.substring(0, 40) : cleaned;
    }
}
