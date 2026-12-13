package io.github.rakshitsharma0402.dataorbit.processing.api;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A native transformation of a {@code transform} node (specification 06, section 2.1). The engine
 * turns each into generated SQL with quoted identifiers and bound values; no part of an operation is
 * ever pasted into SQL as text.
 */
public sealed interface NativeOperation {

    /** Keeps only the named columns, in the given order. */
    record Select(List<String> columns) implements NativeOperation {
        public Select {
            columns = List.copyOf(columns);
        }
    }

    /** Renames columns; the map is from the old name to the new name. */
    record Rename(Map<String, String> names) implements NativeOperation {
        public Rename {
            names = Map.copyOf(names);
        }
    }

    /** Keeps the rows for which every condition holds. */
    record Filter(List<Condition> conditions) implements NativeOperation {
        public Filter {
            conditions = List.copyOf(conditions);
        }
    }

    /** Converts columns to types; a value that cannot be converted fails the node. */
    record Cast(Map<String, CastType> types) implements NativeOperation {
        public Cast {
            types = Map.copyOf(types);
        }
    }

    /**
     * Keeps the first row of each group of rows with equal keys (all columns when {@code keys} is
     * empty), in their original order.
     */
    record Deduplicate(List<String> keys) implements NativeOperation {
        public Deduplicate {
            keys = List.copyOf(keys);
        }
    }

    /** Sorts by the keys, nulls last; rows with equal keys keep their original order. */
    record Sort(List<SortKey> keys) implements NativeOperation {
        public Sort {
            keys = List.copyOf(keys);
        }
    }

    /**
     * Appends the rows of all inputs, in input order. By name, columns are matched by name (a column
     * missing from an input is null there); otherwise by position, which needs equal column counts.
     */
    record Union(boolean byName) implements NativeOperation {
    }

    /** One filter condition. {@code value} is a scalar, a list of scalars for {@code IN}, or null. */
    record Condition(String column, Comparison op, Object value) {
        public Condition {
            Objects.requireNonNull(column, "column");
            Objects.requireNonNull(op, "op");
        }
    }

    /** One sort key. */
    record SortKey(String column, boolean descending) {
        public SortKey {
            Objects.requireNonNull(column, "column");
        }
    }

    /** The comparisons of a filter condition. */
    enum Comparison {
        EQ, NE, LT, LE, GT, GE, IN, NOT_IN, IS_NULL, NOT_NULL
    }

    /** The target types of a cast. */
    enum CastType {
        STRING, INTEGER, DECIMAL, DOUBLE, BOOLEAN, DATE, TIMESTAMP
    }
}
