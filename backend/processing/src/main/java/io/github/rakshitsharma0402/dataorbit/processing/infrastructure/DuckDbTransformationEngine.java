package io.github.rakshitsharma0402.dataorbit.processing.infrastructure;

import io.github.rakshitsharma0402.dataorbit.processing.api.TransformationEngine;
import io.github.rakshitsharma0402.dataorbit.processing.api.TransformationSession;
import java.io.IOException;
import java.util.Objects;

/** The transformation engine on embedded DuckDB: one sandboxed in-memory database per session (ADR-0009). */
public final class DuckDbTransformationEngine implements TransformationEngine {

    private final DuckDbSettings settings;

    public DuckDbTransformationEngine(DuckDbSettings settings) {
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    @Override
    public TransformationSession open() throws IOException {
        return new DuckDbSession(SandboxedDuckDb.open(settings));
    }
}
