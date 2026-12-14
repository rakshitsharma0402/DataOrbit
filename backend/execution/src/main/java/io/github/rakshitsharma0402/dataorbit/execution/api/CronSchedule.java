package io.github.rakshitsharma0402.dataorbit.execution.api;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Objects;
import org.springframework.scheduling.support.CronExpression;

/**
 * A five-field cron expression (minute, hour, day of month, month, day of week) evaluated in a time
 * zone (specification 06, section 2.2). Slots follow the zone's wall clock, so a daily 02:00 stays at
 * 02:00 local time across daylight-saving changes. A local time that does not exist on a given day
 * (skipped when clocks go forward) has no slot that day, and a local time that occurs twice (when
 * clocks go back) fires once, at its first occurrence.
 */
public final class CronSchedule {

    /** The longest expression accepted. */
    public static final int MAX_LENGTH = 200;

    private final String expression;
    private final ZoneId zone;
    private final CronExpression cron;

    private CronSchedule(String expression, ZoneId zone, CronExpression cron) {
        this.expression = expression;
        this.zone = zone;
        this.cron = cron;
    }

    /**
     * Parses an expression and a zone ID.
     *
     * @throws IllegalArgumentException with a safe message when either is invalid or the expression never fires
     */
    public static CronSchedule parse(String expression, String timeZone) {
        Objects.requireNonNull(expression, "expression");
        Objects.requireNonNull(timeZone, "timeZone");
        String trimmed = expression.trim();
        if (trimmed.length() > MAX_LENGTH || trimmed.split("\\s+").length != 5) {
            throw new IllegalArgumentException("A cron expression has five fields: minute hour day month weekday.");
        }
        ZoneId zone;
        try {
            zone = ZoneId.of(timeZone);
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("'" + shorten(timeZone) + "' is not a known time zone.");
        }
        CronExpression cron;
        try {
            cron = CronExpression.parse("0 " + trimmed);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("The cron expression is not valid.");
        }
        CronSchedule schedule = new CronSchedule(trimmed, zone, cron);
        if (schedule.nextAfter(Instant.parse("2000-01-01T00:00:00Z")) == null) {
            throw new IllegalArgumentException("The cron expression never fires.");
        }
        return schedule;
    }

    /** The first slot strictly after {@code instant}, or {@code null} if there is none. */
    public Instant nextAfter(Instant instant) {
        ZonedDateTime next = cron.next(ZonedDateTime.ofInstant(instant, zone));
        // A local time that occurs twice when clocks go back fires only at its first occurrence.
        while (next != null && !next.equals(next.withEarlierOffsetAtOverlap())) {
            next = cron.next(next);
        }
        return next == null ? null : next.toInstant();
    }

    public String expression() {
        return expression;
    }

    public ZoneId zone() {
        return zone;
    }

    private static String shorten(String value) {
        String clean = value.replaceAll("\\p{Cntrl}", "");
        return clean.length() <= 64 ? clean : clean.substring(0, 64);
    }
}
