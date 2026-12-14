package io.github.rakshitsharma0402.dataorbit.execution.api;

/** States of a schedule (specification 03, section 3.6). */
public enum ScheduleState {
    /** Fires at {@code nextFireAt}. */
    ACTIVE,
    /** Kept but not firing; reserved for a later pause action. */
    PAUSED,
    /** A one-time schedule that has fired, or whose time had passed when it was created. */
    FINISHED,
    /** Replaced when its subject's schedules were replaced; kept because jobs refer to it. */
    REPLACED
}
