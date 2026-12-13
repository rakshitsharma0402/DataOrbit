package io.github.rakshitsharma0402.dataorbit.pipelines.domain;

import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.SourceFormat;
import io.github.rakshitsharma0402.dataorbit.processing.api.SqlInspector;
import java.util.List;
import java.util.Objects;
import tools.jackson.databind.JsonNode;

/**
 * Steps 1 to 4 of specification 06, section 1: size limit, parse, schema, semantic rules. Later steps
 * run only when earlier ones passed, because the semantic rules assume a schema-valid value.
 */
public final class DefinitionValidator {

    private final DefinitionSchema schema;
    private final SemanticRules semantic;

    public DefinitionValidator(SqlInspector sql) {
        this.schema = new DefinitionSchema();
        this.semantic = new SemanticRules(Objects.requireNonNull(sql, "sql"));
    }

    /** A checked definition: valid with its canonical form, graph and plan order, or its errors. */
    public record Checked(JsonNode parsed, JsonNode canonical, PipelineDefinition definition, List<String> plan,
            List<FieldError> errors) {

        public Checked {
            errors = List.copyOf(errors);
            plan = plan == null ? List.of() : List.copyOf(plan);
        }

        public boolean valid() {
            return errors.isEmpty();
        }
    }

    public Checked check(SourceFormat format, String text) {
        DefinitionText.Parsed parsed = DefinitionText.parse(format, text);
        if (parsed.value() == null) {
            return new Checked(null, null, null, null, parsed.errors());
        }
        List<FieldError> schemaErrors = schema.validate(parsed.value());
        if (!schemaErrors.isEmpty()) {
            return new Checked(parsed.value(), null, null, null, schemaErrors);
        }
        JsonNode canonical = Canonical.of(parsed.value());
        PipelineDefinition definition = PipelineDefinition.read(canonical);
        List<FieldError> semanticErrors = semantic.check(definition);
        List<String> plan = semanticErrors.isEmpty() ? PipelineGraph.order(definition).orElseThrow() : null;
        return new Checked(parsed.value(), canonical, definition, plan, semanticErrors);
    }
}
