package io.github.rakshitsharma0402.dataorbit.governance.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import java.time.Instant;

/**
 * What to read from the audit log. Every field is optional ({@code null}); set fields must all match.
 *
 * @param actor         only records of this account
 * @param action        only this action
 * @param resourceType  only records about resources of this type
 * @param resourceId    only records about this resource (with or without {@code resourceType})
 * @param from          only records that occurred at or after this instant
 * @param to            only records that occurred before this instant
 * @param afterSequence only records after this sequence (0 for all), to follow the log
 */
public record AuditFilter(AccountId actor, String action, String resourceType, String resourceId, Instant from,
        Instant to, long afterSequence) {

    public AuditFilter {
        if (afterSequence < 0) {
            throw new IllegalArgumentException("afterSequence must be 0 or more");
        }
    }

    /** No restriction. */
    public static AuditFilter all() {
        return new AuditFilter(null, null, null, null, null, null, 0);
    }
}
