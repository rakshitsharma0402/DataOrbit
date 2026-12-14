package io.github.rakshitsharma0402.dataorbit.execution.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Cron schedules in a time zone (#116): wall-clock slots, daylight-saving changes, invalid input. */
class CronScheduleTest {

    @Test
    void slotsFollowTheWallClockOfTheTimeZone() {
        CronSchedule kolkata = CronSchedule.parse("30 2 * * *", "Asia/Kolkata");
        // 02:30 in Kolkata (UTC+05:30) is 21:00 UTC on the previous day.
        assertThat(kolkata.nextAfter(Instant.parse("2027-01-10T12:00:00Z"))).isEqualTo("2027-01-10T21:00:00Z");
        CronSchedule utc = CronSchedule.parse("30 2 * * *", "UTC");
        assertThat(utc.nextAfter(Instant.parse("2027-01-10T12:00:00Z"))).isEqualTo("2027-01-11T02:30:00Z");
        CronSchedule weekdays = CronSchedule.parse("0 9 * * MON-FRI", "America/New_York");
        // Saturday 2027-01-09: the next weekday 09:00 in New York (UTC-5) is Monday 14:00 UTC.
        assertThat(weekdays.nextAfter(Instant.parse("2027-01-09T12:00:00Z"))).isEqualTo("2027-01-11T14:00:00Z");
    }

    @Test
    void daylightSavingChangesKeepTheLocalTimeAndFireOncePerDay() {
        CronSchedule london = CronSchedule.parse("0 2 * * *", "Europe/London");
        // Winter: 02:00 GMT is 02:00 UTC; summer: 02:00 BST is 01:00 UTC.
        assertThat(london.nextAfter(Instant.parse("2027-03-20T12:00:00Z"))).isEqualTo("2027-03-21T02:00:00Z");
        assertThat(london.nextAfter(Instant.parse("2027-04-10T12:00:00Z"))).isEqualTo("2027-04-11T01:00:00Z");

        // 2027-03-28: clocks go from 01:00 to 02:00, so 01:30 does not exist that day and that day has
        // no slot; the next is 01:30 BST on 2027-03-29.
        CronSchedule spring = CronSchedule.parse("30 1 * * *", "Europe/London");
        assertThat(spring.nextAfter(Instant.parse("2027-03-27T12:00:00Z"))).isEqualTo("2027-03-29T00:30:00Z");

        // 2027-10-31: clocks go from 02:00 back to 01:00, so 01:30 happens twice; it fires once.
        CronSchedule autumn = CronSchedule.parse("30 1 * * *", "Europe/London");
        Instant once = autumn.nextAfter(Instant.parse("2027-10-30T12:00:00Z"));
        assertThat(once).isEqualTo("2027-10-31T00:30:00Z");
        assertThat(autumn.nextAfter(once)).isEqualTo("2027-11-01T01:30:00Z");
        assertThat(autumn.nextAfter(Instant.parse("2027-10-31T00:30:05Z"))).isEqualTo("2027-11-01T01:30:00Z");
    }

    @Test
    void invalidExpressionsAndZonesAreRefusedWithSafeMessages() {
        assertThatThrownBy(() -> CronSchedule.parse("0 2 * *", "UTC")).hasMessageContaining("five fields");
        assertThatThrownBy(() -> CronSchedule.parse("0 0 2 * * *", "UTC")).hasMessageContaining("five fields");
        assertThatThrownBy(() -> CronSchedule.parse("61 2 * * *", "UTC")).hasMessage("The cron expression is not valid.");
        assertThatThrownBy(() -> CronSchedule.parse("0 2 * * *", "Mars/Olympus"))
                .hasMessage("'Mars/Olympus' is not a known time zone.");
        assertThatThrownBy(() -> CronSchedule.parse("0 0 30 2 *", "UTC")).hasMessage("The cron expression never fires.");
    }
}
