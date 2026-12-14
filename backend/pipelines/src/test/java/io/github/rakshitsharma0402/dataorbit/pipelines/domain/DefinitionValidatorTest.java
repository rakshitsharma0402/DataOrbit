package io.github.rakshitsharma0402.dataorbit.pipelines.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.SourceFormat;
import io.github.rakshitsharma0402.dataorbit.processing.infrastructure.DuckDbSqlInspector;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The examples of specification 06 are the fixtures: each gives the documented result (section 3.1),
 * so the examples and the validator cannot drift apart.
 */
class DefinitionValidatorTest {

    static final Path EXAMPLES = Path.of("..", "..", "docs", "design", "v2", "pipeline", "examples");
    static final DefinitionValidator VALIDATOR = new DefinitionValidator(new DuckDbSqlInspector());

    static DefinitionValidator.Checked check(String file) throws IOException {
        SourceFormat format = file.endsWith(".json") ? SourceFormat.JSON : SourceFormat.YAML;
        return VALIDATOR.check(format, Files.readString(EXAMPLES.resolve(file)));
    }

    static List<String> lines(DefinitionValidator.Checked checked) {
        return checked.errors().stream().map(e -> e.field() + " " + e.code() + ": " + e.message()).toList();
    }

    @ParameterizedTest
    @ValueSource(strings = {"valid/01-daily-sales-summary.yaml", "valid/01-daily-sales-summary.json",
            "valid/02-clean-customers.yaml", "valid/03-merge-regional-orders.json"})
    void validExamplesAreValid(String file) throws IOException {
        DefinitionValidator.Checked checked = check(file);
        assertThat(lines(checked)).isEmpty();
        assertThat(checked.plan()).isNotEmpty();
    }

    @Test
    void yamlAndJsonFormsOfOneDefinitionHaveTheSameCanonicalForm() throws IOException {
        DefinitionValidator.Checked yaml = check("valid/01-daily-sales-summary.yaml");
        DefinitionValidator.Checked json = check("valid/01-daily-sales-summary.json");
        assertThat(Canonical.text(yaml.canonical())).isEqualTo(Canonical.text(json.canonical()));
        assertThat(Canonical.sha256(yaml.canonical())).isEqualTo(Canonical.sha256(json.canonical()));
        // Defaults are applied in the canonical form.
        assertThat(yaml.canonical().get("inputs").get("orders").get("version").asString()).isEqualTo("latest");
        assertThat(yaml.canonical().get("nodes").get(1).get("blocking").asBoolean()).isTrue();
        assertThat(yaml.canonical().get("schedules").get(0).get("timeZone").asString()).isEqualTo("Europe/London");
    }

    @Test
    void thePlanIsATopologicalOrderOfTheGraph() throws IOException {
        assertThat(check("valid/01-daily-sales-summary.yaml").plan()).containsExactly("summarize", "check_summary", "save");
        assertThat(check("valid/03-merge-regional-orders.json").plan()).containsExactly("combined", "sorted", "checks", "save");
        assertThat(check("valid/02-clean-customers.yaml").plan())
                .containsExactly("active_only", "renamed", "typed", "unique_customers", "save");
    }

    @Test
    void pythonNodeIsAnUnknownNodeType() throws IOException {
        DefinitionValidator.Checked checked = check("invalid/01-python-node.yaml");
        assertThat(checked.canonical()).isNull();
        assertThat(checked.errors()).extracting(FieldError::field, FieldError::code)
                .contains(org.assertj.core.groups.Tuple.tuple("/nodes/0/type", "SCHEMA_ENUM"));
    }

    @Test
    void missingFieldsAreSchemaErrors() throws IOException {
        DefinitionValidator.Checked checked = check("invalid/02-missing-fields.json");
        assertThat(lines(checked)).contains(
                " SCHEMA_REQUIRED: required property 'inputs' not found",
                " SCHEMA_REQUIRED: required property 'outputs' not found",
                "/nodes/0 SCHEMA_REQUIRED: required property 'output' not found");
        assertThat(lines(checked)).anyMatch(line -> line.startsWith("/name SCHEMA_PATTERN"));
        // Alternatives for other node types are not reported.
        assertThat(lines(checked)).noneMatch(line -> line.contains("'query'") || line.contains("SCHEMA_CONST"));
    }

    @Test
    void unknownSchemaVersionIsASchemaError() throws IOException {
        // The example also leaves out inputs and outputs; section 3.1 shows the schemaVersion error.
        assertThat(check("invalid/03-unknown-schema-version.yaml").errors()).extracting(FieldError::field, FieldError::code)
                .contains(org.assertj.core.groups.Tuple.tuple("/schemaVersion", "SCHEMA_CONST"));
    }

    @Test
    void aCycleIsASemanticError() throws IOException {
        assertThat(lines(check("invalid/04-cycle.yaml")))
                .containsExactly("/nodes GRAPH_CYCLE: the dependency graph has a cycle among a, b, save");
    }

    @Test
    void unknownReferencesAndFileReadsAreSemanticErrors() throws IOException {
        assertThat(lines(check("invalid/05-unknown-reference-and-file-read.yaml"))).containsExactlyInAnyOrder(
                "/nodes/0/inputs UNKNOWN_REFERENCE: 'customers' is neither an input nor a node.",
                "/nodes/0/query SQL_EXTERNAL_ACCESS: 'read_csv' is not allowed (no file, network or catalog access)",
                "/nodes/1/output UNKNOWN_OUTPUT: 'other' is not a declared output.",
                "/outputs/result OUTPUT_NOT_WRITTEN_ONCE: must be written by exactly one write node (found 0)");
    }
}
