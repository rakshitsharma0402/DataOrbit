package io.github.rakshitsharma0402.dataorbit.kernel.api;

import java.util.Objects;

/**
 * A stable, machine-readable error code with its category and fixed title (specification 05,
 * section 4). Codes are never reused for a different meaning. Each module declares its own codes as
 * constants.
 *
 * @param code     the code in upper snake case, for example {@code WORKSPACE_NOT_FOUND}
 * @param category what kind of failure it is
 * @param title    a short, fixed title for the code
 */
public record ErrorCode(String code, ErrorCategory category, String title) {

    public ErrorCode {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(title, "title");
        if (!code.matches("[A-Z][A-Z0-9_]{1,63}")) {
            throw new IllegalArgumentException("code must be upper snake case");
        }
    }
}
