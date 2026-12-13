package io.github.rakshitsharma0402.dataorbit.execution.infrastructure;

/**
 * Another DataOrbit backend already owns this database (ADR-0002). Startup stops before this
 * process accepts any work.
 */
public final class RuntimeOwnershipException extends RuntimeException {

    private final String database;

    public RuntimeOwnershipException(String database) {
        super("Another DataOrbit backend already owns database '" + database + "'.");
        this.database = database;
    }

    public String database() {
        return database;
    }
}
