package io.github.rakshitsharma0402.dataorbit.pipelines.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.pipelines.api.SourceFormat;
import java.util.List;
import org.junit.jupiter.api.Test;

/** One test per semantic rule of specification 06, section 4, each with its stable code and pointer. */
class SemanticRulesTest {

    private static final String HEAD = """
            schemaVersion: 1
            name: rules
            parameters:
              min_amount: {type: number, default: 0}
            inputs:
              orders: {asset: orders}
              more: {asset: more}
            outputs:
              result: {asset: result, format: csv}
            nodes:
            """;

    private static List<String> errors(String nodes) {
        return DefinitionValidatorTest.lines(DefinitionValidatorTest.VALIDATOR.check(SourceFormat.YAML, HEAD + nodes));
    }

    private static String write(String input) {
        return "  - {id: save, type: write, inputs: [" + input + "], output: result}\n";
    }

    private static String sql(String id, String inputs, String query) {
        return "  - id: " + id + "\n    type: sql\n    inputs: [" + inputs + "]\n    query: \"" + query + "\"\n";
    }

    @Test
    void aValidDefinitionPasses() {
        assertThat(errors(sql("q", "orders, more", "SELECT o.* FROM orders o JOIN more m USING (id) WHERE o.amount >= $min_amount")
                + write("q"))).isEmpty();
    }

    @Test
    void duplicateNodeId() {
        assertThat(errors(sql("q", "orders", "SELECT 1 FROM orders") + sql("q", "orders", "SELECT 2 FROM orders")
                + sql("orders", "more", "SELECT 3 FROM more") + write("q")))
                .contains("/nodes/1/id DUPLICATE_NODE_ID: Another node already has the ID 'q'.",
                        "/nodes/2/id DUPLICATE_NODE_ID: 'orders' is already the alias of an input.");
    }

    @Test
    void unknownReference() {
        assertThat(errors(sql("q", "orders", "SELECT 1 FROM orders").replace("    query", "    dependsOn: [nope]\n    query")
                + write("missing")))
                .contains("/nodes/0/dependsOn UNKNOWN_REFERENCE: 'nope' is not a node.",
                        "/nodes/1/inputs UNKNOWN_REFERENCE: 'missing' is neither an input nor a node.");
    }

    @Test
    void graphCycle() {
        assertThat(errors(sql("a", "orders", "SELECT * FROM orders").replace("    query", "    dependsOn: [save]\n    query")
                + write("a"))).contains("/nodes GRAPH_CYCLE: the dependency graph has a cycle among a, save");
    }

    @Test
    void unknownOutputAndOutputNotWrittenOnce() {
        assertThat(errors(sql("q", "orders", "SELECT 1 FROM orders") + write("q")
                + "  - {id: save2, type: write, inputs: [q], output: result}\n"
                + "  - {id: save3, type: write, inputs: [q], output: elsewhere}\n"))
                .contains("/outputs/result OUTPUT_NOT_WRITTEN_ONCE: must be written by exactly one write node (found 2)",
                        "/nodes/3/output UNKNOWN_OUTPUT: 'elsewhere' is not a declared output.");
    }

    @Test
    void inputCount() {
        assertThat(errors("  - {id: u, type: transform, inputs: [orders], operation: {union: {byName: true}}}\n"
                + "  - {id: s, type: transform, inputs: [orders, more], operation: {select: [id]}}\n" + write("u")))
                .contains("/nodes/0/inputs INPUT_COUNT: A union takes two or more inputs.",
                        "/nodes/1/inputs INPUT_COUNT: This operation takes exactly one input.");
    }

    @Test
    void sqlNotSingleSelectIsDecidedByDuckDbsParser() {
        assertThat(errors(sql("q", "orders", "SELECT 1 FROM orders; SELECT 2 FROM orders") + write("q")))
                .contains("/nodes/0/query SQL_NOT_SINGLE_SELECT: The query must be exactly one SELECT statement.");
        for (String statement : List.of("DELETE FROM orders", "COPY orders TO 'x.csv'", "ATTACH 'x.db'",
                "INSTALL httpfs", "LOAD httpfs", "PRAGMA version", "SET threads = 8", "CALL pragma_version()",
                "CREATE TABLE x AS SELECT * FROM orders", "SELEC 1")) {
            assertThat(errors(sql("q", "orders", statement) + write("q")))
                    .as(statement).anyMatch(e -> e.startsWith("/nodes/0/query SQL_NOT_SINGLE_SELECT"));
        }
        // A WITH ... SELECT is one SELECT, and its own table names are not inputs.
        assertThat(errors(sql("q", "orders", "WITH big AS (SELECT * FROM orders WHERE amount > 10) SELECT * FROM big")
                + write("q"))).isEmpty();
        // Text that merely contains a forbidden word is fine: the check reads the parsed statement.
        assertThat(errors(sql("q", "orders", "SELECT 'read_csv(1); DROP TABLE x' AS note FROM orders") + write("q")))
                .isEmpty();
    }

    @Test
    void sqlExternalAccess() {
        assertThat(errors(sql("q", "orders", "SELECT * FROM read_parquet('/tmp/x.parquet')") + write("q")))
                .contains("/nodes/0/query SQL_EXTERNAL_ACCESS: 'read_parquet' is not allowed (no file, network or catalog access)");
        assertThat(errors(sql("q", "orders", "SELECT * FROM 'data.csv'") + write("q")))
                .anyMatch(e -> e.startsWith("/nodes/0/query SQL_EXTERNAL_ACCESS: 'data.csv'"));
        assertThat(errors(sql("q", "orders", "SELECT * FROM more") + write("q")))
                .contains("/nodes/0/query SQL_EXTERNAL_ACCESS: 'more' is not one of the node's inputs; a query reads only its input tables.");
        assertThat(errors(sql("q", "orders", "SELECT * FROM information_schema.tables") + write("q")))
                .anyMatch(e -> e.startsWith("/nodes/0/query SQL_EXTERNAL_ACCESS: 'tables'"));
        assertThat(errors(sql("q", "orders", "SELECT * FROM orders WHERE id IN (SELECT id FROM glob('/etc/*'))") + write("q")))
                .anyMatch(e -> e.contains("'glob' is not allowed"));
        assertThat(errors(sql("q", "orders", "SELECT current_setting('temp_directory') AS t FROM orders") + write("q")))
                .contains("/nodes/0/query SQL_EXTERNAL_ACCESS: 'current_setting' is not allowed: a query reads only its input tables.");
    }

    @Test
    void undeclaredParameter() {
        assertThat(errors(sql("q", "orders", "SELECT * FROM orders WHERE amount > $max_amount") + write("q")))
                .contains("/nodes/0/query UNDECLARED_PARAMETER: '$max_amount' is not a declared parameter.");
    }

    @Test
    void parameterDefaultMustHaveItsType() {
        List<String> errors = DefinitionValidatorTest.lines(DefinitionValidatorTest.VALIDATOR.check(SourceFormat.YAML,
                HEAD.replace("{type: number, default: 0}", "{type: date, default: tomorrow}")
                        + sql("q", "orders", "SELECT 1 FROM orders") + write("q")));
        assertThat(errors).contains(
                "/parameters/min_amount/default PARAMETER_DEFAULT_INVALID: The default does not have the parameter's type.");
    }

    @Test
    void qualityRulesAreCheckedLikeAnAssetsRules() {
        assertThat(errors("  - id: c\n    type: quality\n    inputs: [orders]\n    rules:\n"
                + "      - {rule: range, column: amount, min: 10, max: 1}\n"
                + "      - {rule: pattern, column: code, pattern: \"(\"}\n"
                + "      - {rule: unique, columns: [a, b]}\n"
                + "      - {rule: notNull}\n" + write("orders")))
                .contains("/nodes/0/rules/0/max QUALITY_RULE_INVALID: The maximum is below the minimum.",
                        "/nodes/0/rules/1/pattern QUALITY_RULE_INVALID: The pattern is not a valid regular expression.",
                        "/nodes/0/rules/2/columns QUALITY_RULE_INVALID: A unique rule checks one column; build a combined key in a sql node to check several.",
                        "/nodes/0/rules/3 QUALITY_RULE_INVALID: The rule needs a column.");
    }
}
