package io.github.rakshitsharma0402.dataorbit.processing.api;

import java.util.Objects;
import java.util.Set;

/**
 * What DuckDB's parser found in a query text (see {@link SqlInspector}).
 *
 * @param parseError     a short, safe description of why the text does not parse as one or more
 *                       {@code SELECT} statements, or {@code null} when it does. Statements other than
 *                       {@code SELECT} (DDL, DML, {@code COPY}, {@code ATTACH}, {@code PRAGMA},
 *                       {@code SET}, {@code CALL}, ...) are reported here too, because DuckDB only
 *                       serializes {@code SELECT} statements
 * @param statementCount how many statements the text holds; 0 when it does not parse
 * @param tables         the tables the statement reads by name, lowercase, without the names of its
 *                       own common table expressions
 * @param qualifiedTables tables named with a schema or catalog (such as {@code information_schema.tables}),
 *                       which a pipeline statement may never read
 * @param tableFunctions the table functions it calls ({@code read_csv}, {@code glob}, ...), lowercase
 * @param parameters     the names of its {@code $name} placeholders
 * @param functions      the scalar and aggregate functions it calls, lowercase
 */
public record SqlInspection(String parseError, int statementCount, Set<String> tables, Set<String> qualifiedTables,
        Set<String> tableFunctions, Set<String> parameters, Set<String> functions) {

    /**
     * Scalar functions a pipeline statement may not call: they read the engine's own settings, which
     * include local paths, rather than data.
     */
    public static final Set<String> REFUSED_FUNCTIONS = Set.of("current_setting");

    public SqlInspection {
        tables = Set.copyOf(Objects.requireNonNull(tables, "tables"));
        qualifiedTables = Set.copyOf(Objects.requireNonNull(qualifiedTables, "qualifiedTables"));
        tableFunctions = Set.copyOf(Objects.requireNonNull(tableFunctions, "tableFunctions"));
        parameters = Set.copyOf(Objects.requireNonNull(parameters, "parameters"));
        functions = Set.copyOf(Objects.requireNonNull(functions, "functions"));
    }

    /** A text that is not one or more {@code SELECT} statements. */
    public static SqlInspection notSelect(String parseError) {
        return new SqlInspection(Objects.requireNonNull(parseError, "parseError"), 0, Set.of(), Set.of(), Set.of(),
                Set.of(), Set.of());
    }

    /** The functions it calls that no pipeline statement may call ({@link #REFUSED_FUNCTIONS}). */
    public Set<String> refusedFunctions() {
        Set<String> refused = new java.util.TreeSet<>(functions);
        refused.retainAll(REFUSED_FUNCTIONS);
        return refused;
    }

    /** Whether the text is exactly one {@code SELECT} (or {@code WITH ... SELECT}) statement. */
    public boolean singleSelect() {
        return parseError == null && statementCount == 1;
    }
}
