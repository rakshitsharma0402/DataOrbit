package io.github.rakshitsharma0402.dataorbit.app;

import io.github.rakshitsharma0402.dataorbit.execution.infrastructure.RuntimeOwnershipException;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/**
 * Turns a second start against an owned database into Spring Boot's short "APPLICATION FAILED TO
 * START" report. It names only the database: never its URL or credentials. Registered in
 * {@code META-INF/spring.factories}.
 */
class RuntimeOwnershipFailureAnalyzer extends AbstractFailureAnalyzer<RuntimeOwnershipException> {

    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, RuntimeOwnershipException cause) {
        return new FailureAnalysis(
                cause.getMessage() + " Only one backend may run per database (ADR-0002).",
                "Stop the other DataOrbit backend that uses database '" + cause.database()
                        + "', then start DataOrbit again.",
                cause);
    }
}
