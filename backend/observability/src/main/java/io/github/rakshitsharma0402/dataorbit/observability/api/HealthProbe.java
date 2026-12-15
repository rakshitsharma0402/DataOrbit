package io.github.rakshitsharma0402.dataorbit.observability.api;

/** The port through which the overview reads the application's health; the application wires it. */
@FunctionalInterface
public interface HealthProbe {

    /** The overall health status, for example {@code UP}. */
    String status();
}
