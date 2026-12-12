package io.github.rakshitsharma0402.dataorbit.web.application;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/**
 * Entity tags for optimistic concurrency (specification 05, section 2.5): a strong tag derived from
 * the resource's {@code updatedAt}, which changes with every change of the row.
 */
final class ETags {

    private ETags() {
    }

    static String of(Instant updatedAt) {
        long micros = ChronoUnit.MICROS.between(Instant.EPOCH, updatedAt);
        return "\"" + Long.toHexString(micros) + "\"";
    }

    /** The instant an {@code If-Match} value names, if it is one of ours. */
    static Optional<Instant> parse(String ifMatch) {
        if (ifMatch == null) {
            return Optional.empty();
        }
        String value = ifMatch.strip();
        if (value.length() < 3 || value.charAt(0) != '"' || value.charAt(value.length() - 1) != '"') {
            return Optional.empty();
        }
        try {
            long micros = Long.parseUnsignedLong(value.substring(1, value.length() - 1), 16);
            return Optional.of(Instant.EPOCH.plus(micros, ChronoUnit.MICROS));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
