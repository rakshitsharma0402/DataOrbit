package io.github.rakshitsharma0402.dataorbit.experiment.csv;

/**
 * One diagnostic. {@code line} is the one-based physical line where the offending logical record
 * begins, or {@code null} when no trustworthy position exists (handbook chapter 08).
 */
public record Issue(Code code, Long line) {

    @Override
    public String toString() {
        return code + "@" + (line == null ? "?" : line);
    }
}
