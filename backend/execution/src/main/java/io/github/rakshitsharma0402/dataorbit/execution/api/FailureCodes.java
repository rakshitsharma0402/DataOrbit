package io.github.rakshitsharma0402.dataorbit.execution.api;

import java.util.Objects;
import java.util.regex.Pattern;

/** Checks the failure code and safe diagnostic that handlers report. */
final class FailureCodes {

    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{1,63}");

    private FailureCodes() {
    }

    static void check(String failureCode, String safeDiagnostic) {
        Objects.requireNonNull(failureCode, "failureCode");
        Objects.requireNonNull(safeDiagnostic, "safeDiagnostic");
        if (!CODE.matcher(failureCode).matches()) {
            throw new IllegalArgumentException("failureCode must be upper snake case");
        }
        if (safeDiagnostic.length() > 1000) {
            throw new IllegalArgumentException("safeDiagnostic must have at most 1000 characters");
        }
    }
}
