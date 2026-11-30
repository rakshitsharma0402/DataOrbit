package io.github.rakshitsharma0402.dataorbit.experiment.csv;

/** The workbook's four outcomes per fixture and candidate (handbook chapter 28). */
enum Verdict {
    /** Correct, and every rule the fixture exercises is enforced by the library itself. */
    PASS,
    /** Correct only because adapter code enforces at least one of the fixture's rules. */
    PASS_WITH_ADAPTER,
    /** Wrong result, unexpected exception, or a result that cannot be produced safely. */
    FAIL,
    /** Not tested, with a stated reason. */
    UNVERIFIED
}
