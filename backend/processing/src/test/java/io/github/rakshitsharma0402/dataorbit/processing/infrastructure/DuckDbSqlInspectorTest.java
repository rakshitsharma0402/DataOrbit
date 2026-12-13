package io.github.rakshitsharma0402.dataorbit.processing.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.processing.api.SqlInspection;
import org.junit.jupiter.api.Test;

/** The SQL checks of specification 06 read DuckDB's parsed statement, not the text. */
class DuckDbSqlInspectorTest {

    private final DuckDbSqlInspector inspector = new DuckDbSqlInspector();

    @Test
    void aSelectReportsItsTablesAndParameters() {
        SqlInspection inspection = inspector.inspect(
                "WITH recent AS (SELECT * FROM Orders WHERE day >= $since) "
                        + "SELECT r.*, c.name FROM recent r JOIN customers c ON c.id = r.customer_id WHERE r.amount > $min");
        assertThat(inspection.singleSelect()).isTrue();
        assertThat(inspection.tables()).containsExactlyInAnyOrder("orders", "customers");
        assertThat(inspection.parameters()).containsExactlyInAnyOrder("since", "min");
        assertThat(inspection.tableFunctions()).isEmpty();
    }

    @Test
    void unionsAndSubqueriesAreWalked() {
        SqlInspection inspection = inspector.inspect(
                "SELECT id FROM a UNION ALL SELECT id FROM (SELECT id FROM read_json('x.json')) WHERE id IN (SELECT id FROM b)");
        assertThat(inspection.singleSelect()).isTrue();
        assertThat(inspection.tables()).containsExactlyInAnyOrder("a", "b");
        assertThat(inspection.tableFunctions()).containsExactly("read_json");
    }

    @Test
    void otherStatementsAndSeveralStatementsAreNotASingleSelect() {
        assertThat(inspector.inspect("SELECT 1; SELECT 2").statementCount()).isEqualTo(2);
        assertThat(inspector.inspect("SELECT 1; SELECT 2").singleSelect()).isFalse();
        for (String statement : new String[] {"COPY t TO 'x.csv'", "ATTACH 'x.db'", "INSTALL httpfs", "PRAGMA version",
                "SET threads = 1", "CREATE TABLE t (a INT)", "INSERT INTO t VALUES (1)", "DROP TABLE t", "SELEC 1"}) {
            SqlInspection inspection = inspector.inspect(statement);
            assertThat(inspection.singleSelect()).as(statement).isFalse();
            assertThat(inspection.parseError()).as(statement).isNotBlank();
        }
    }

    @Test
    void qualifiedNamesAndFileNamesAreReported() {
        assertThat(inspector.inspect("SELECT * FROM information_schema.tables").qualifiedTables()).containsExactly("tables");
        assertThat(inspector.inspect("SELECT * FROM 'data.parquet'").tables()).containsExactly("data.parquet");
        assertThat(inspector.inspect("SELECT 'read_csv(1)' AS text").tableFunctions()).isEmpty();
    }
}
