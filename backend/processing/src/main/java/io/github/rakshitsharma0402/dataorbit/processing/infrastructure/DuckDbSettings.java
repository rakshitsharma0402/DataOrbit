package io.github.rakshitsharma0402.dataorbit.processing.infrastructure;

import java.nio.file.Path;
import java.util.Objects;

/**
 * How embedded DuckDB runs (ADR-0009).
 *
 * @param workDirectory  an absolute directory owned by {@code processing}: spooled inputs and DuckDB's
 *                       spill files, removed after each use; never an object key
 * @param memoryLimit    DuckDB's memory limit, such as {@code 256MB} (outside the Java heap)
 * @param threads        DuckDB worker threads
 * @param maxInputBytes  the largest input spooled for one check or read
 */
public record DuckDbSettings(Path workDirectory, String memoryLimit, int threads, long maxInputBytes) {

    public DuckDbSettings {
        Objects.requireNonNull(workDirectory, "workDirectory");
        Objects.requireNonNull(memoryLimit, "memoryLimit");
        if (!workDirectory.isAbsolute()) {
            throw new IllegalArgumentException("workDirectory must be absolute");
        }
        if (!memoryLimit.matches("[1-9][0-9]{0,5}(KB|MB|GB)")) {
            throw new IllegalArgumentException("memoryLimit must look like 256MB");
        }
        if (threads < 1 || threads > 64) {
            throw new IllegalArgumentException("threads must be between 1 and 64");
        }
        if (maxInputBytes < 1) {
            throw new IllegalArgumentException("maxInputBytes must be positive");
        }
    }
}
