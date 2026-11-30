package io.github.rakshitsharma0402.dataorbit.app;

/**
 * Another DataOrbit backend already owns this database (ADR-0002). Startup stops before this
 * process accepts any work.
 */
final class RuntimeOwnershipException extends RuntimeException {

    private final String database;

    RuntimeOwnershipException(String database) {
        super("Another DataOrbit backend already owns database '" + database + "'.");
        this.database = database;
    }

    String database() {
        return database;
    }
}
