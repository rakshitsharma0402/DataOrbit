package io.github.rakshitsharma0402.dataorbit.pipelines.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.SourceFormat;
import org.junit.jupiter.api.Test;

/** Parsing (specification 06, section 1, steps 1 and 2): YAML 1.2 core schema, strict JSON. */
class DefinitionTextTest {

    private static String code(SourceFormat format, String text) {
        DefinitionText.Parsed parsed = DefinitionText.parse(format, text);
        return parsed.errors().stream().map(FieldError::code).findFirst().orElse("OK");
    }

    @Test
    void yamlUsesTheCoreSchemaSoYesAndNoStayStrings() {
        DefinitionText.Parsed parsed = DefinitionText.parse(SourceFormat.YAML,
                "a: yes\nb: no\nc: on\nd: off\ne: true\nf: 012\ng: 1.5\nh: null\ni: ~\n");
        assertThat(parsed.errors()).isEmpty();
        assertThat(parsed.value().toString())
                .isEqualTo("{\"a\":\"yes\",\"b\":\"no\",\"c\":\"on\",\"d\":\"off\",\"e\":true,\"f\":12,\"g\":1.5,"
                        + "\"h\":null,\"i\":null}");
    }

    @Test
    void jsonIsValidYamlAndGivesTheSameValue() {
        String text = "{\"name\": \"x\", \"n\": [1, 2.5, true, null, \"no\"]}";
        assertThat(DefinitionText.parse(SourceFormat.YAML, text).value())
                .isEqualTo(DefinitionText.parse(SourceFormat.JSON, text).value());
    }

    @Test
    void anchorsAliasesMergeKeysTagsAndDuplicatesAreRejected() {
        assertThat(code(SourceFormat.YAML, "a: &x 1\nb: 2\n")).isEqualTo("YAML_ANCHOR");
        assertThat(code(SourceFormat.YAML, "a: &x [1, 2]\nb: *x\n")).isEqualTo("YAML_ANCHOR");
        DefinitionText.Parsed alias = DefinitionText.parse(SourceFormat.YAML, "a: &x [1]\nb: *x\n");
        assertThat(alias.errors()).extracting(FieldError::code).contains("YAML_ALIAS");
        assertThat(code(SourceFormat.YAML, "a:\n  <<: {b: 1}\n")).isEqualTo("YAML_MERGE_KEY");
        assertThat(code(SourceFormat.YAML, "a: !custom 1\n")).isEqualTo("YAML_TAG");
        assertThat(code(SourceFormat.YAML, "a: !!str 1\n")).isEqualTo("YAML_TAG");
        assertThat(code(SourceFormat.YAML, "a: 1\na: 2\n")).isEqualTo("DUPLICATE_KEY");
        assertThat(code(SourceFormat.JSON, "{\"a\": 1, \"a\": 2}")).isEqualTo("DUPLICATE_KEY");
        // A value that merely looks like a merge key is fine.
        assertThat(code(SourceFormat.YAML, "a: \"<<\"\n")).isEqualTo("OK");
    }

    @Test
    void anAliasBombIsRefusedBeforeAnythingIsBuilt() {
        String bomb = "a: &a [x, x, x, x, x, x, x, x, x]\nb: &b [*a, *a, *a, *a, *a, *a, *a, *a, *a]\n"
                + "c: &c [*b, *b, *b, *b, *b, *b, *b, *b, *b]\nd: [*c, *c, *c, *c, *c, *c, *c, *c, *c]\n";
        DefinitionText.Parsed parsed = DefinitionText.parse(SourceFormat.YAML, bomb);
        assertThat(parsed.value()).isNull();
        assertThat(parsed.errors()).extracting(FieldError::code).contains("YAML_ANCHOR", "YAML_ALIAS");
    }

    @Test
    void otherShapesAndSizesAreRejected() {
        assertThat(code(SourceFormat.YAML, "a: 1\n---\nb: 2\n")).isEqualTo("YAML_MULTIPLE_DOCUMENTS");
        assertThat(code(SourceFormat.YAML, "- 1\n- 2\n")).isEqualTo("DEFINITION_NOT_AN_OBJECT");
        assertThat(code(SourceFormat.YAML, "a: [1\n")).isEqualTo("YAML_SYNTAX");
        assertThat(code(SourceFormat.YAML, "a: .nan\n")).isEqualTo("NUMBER_NOT_FINITE");
        assertThat(code(SourceFormat.YAML, "1: a\n")).isEqualTo("NON_STRING_KEY");
        assertThat(code(SourceFormat.JSON, "{\"a\": 1} {}")).isEqualTo("JSON_SYNTAX");
        assertThat(code(SourceFormat.JSON, "{\"a\": NaN}")).isEqualTo("JSON_SYNTAX");
        assertThat(code(SourceFormat.JSON, "  ")).isEqualTo("DEFINITION_EMPTY");
        assertThat(code(SourceFormat.YAML, "a: \"" + "x".repeat(DefinitionText.MAX_BYTES) + "\"\n"))
                .isEqualTo("DEFINITION_TOO_LARGE");
    }

    @Test
    void errorsNameTheLine() {
        DefinitionText.Parsed parsed = DefinitionText.parse(SourceFormat.YAML, "a: 1\nb: 2\na: 3\n");
        assertThat(parsed.errors().getFirst().message()).contains("line 3");
    }
}
