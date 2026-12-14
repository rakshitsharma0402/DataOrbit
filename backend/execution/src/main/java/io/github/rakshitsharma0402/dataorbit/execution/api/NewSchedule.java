package io.github.rakshitsharma0402.dataorbit.execution.api;

import java.time.Instant;
import java.util.Objects;

/**
 * A schedule to create: a cron expression with a time zone, or one instant.
 *
 * @param position       its index in the subject's definition, from 0
 * @param cron           five-field cron expression, or {@code null} for a one-time schedule
 * @param timeZone       the zone the cron expression is evaluated in ({@code UTC} by default)
 * @param runAt          the instant of a one-time schedule, or {@code null}
 * @param parametersJson the run parameter values as a JSON object, never data content
 */
public record NewSchedule(int position, String cron, String timeZone, Instant runAt, String parametersJson) {

    public NewSchedule {
        if ((cron == null) == (runAt == null)) {
            throw new IllegalArgumentException("a schedule has either a cron expression or an instant");
        }
        if (position < 0 || position > 99) {
            throw new IllegalArgumentException("position must be between 0 and 99");
        }
        timeZone = timeZone == null ? "UTC" : timeZone;
        parametersJson = parametersJson == null ? "{}" : parametersJson;
        Objects.requireNonNull(timeZone, "timeZone");
    }

    public static NewSchedule cron(int position, String cron, String timeZone, String parametersJson) {
        return new NewSchedule(position, Objects.requireNonNull(cron, "cron"), timeZone, null, parametersJson);
    }

    public static NewSchedule once(int position, Instant runAt, String parametersJson) {
        return new NewSchedule(position, null, "UTC", Objects.requireNonNull(runAt, "runAt"), parametersJson);
    }
}
