package io.github.rakshitsharma0402.dataorbit.pipelines.domain;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SchemaRegistryConfig;
import com.networknt.schema.SpecificationVersion;
import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Validates a parsed definition against {@code pipeline-definition.schema.json} (JSON Schema 2020-12,
 * format assertions on), the schema of specification 06 copied into this module's resources; a test
 * keeps the copy equal to the document. The verdict is the validator's. Only the error list is
 * shaped: where a {@code oneOf} failed, the errors of the alternatives that clearly do not apply (a
 * different node {@code type}, a missing discriminating property) are left out, so an author sees
 * the problems of the node they meant to write.
 */
public final class DefinitionSchema {

    /** The schema resource, beside this class. */
    public static final String RESOURCE = "pipeline-definition.schema.json";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern BRANCH = Pattern.compile("(\\d+)(?=/|$)");

    private final Schema schema;

    public DefinitionSchema() {
        JsonNode node;
        try (InputStream in = DefinitionSchema.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("the pipeline definition schema is missing");
            }
            node = JSON.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12,
                builder -> builder.schemaRegistryConfig(SchemaRegistryConfig.builder()
                        .formatAssertionsEnabled(true)
                        .locale(Locale.ENGLISH)
                        .build()));
        this.schema = registry.getSchema(node);
    }

    /** The schema errors of a definition, empty when it is valid. */
    public List<FieldError> validate(JsonNode definition) {
        Objects.requireNonNull(definition, "definition");
        List<Problem> problems = new ArrayList<>();
        for (Error error : schema.validate(definition)) {
            problems.add(Problem.of(error));
        }
        List<FieldError> errors = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Problem problem : reduce(problems)) {
            FieldError error = problem.toFieldError();
            if (seen.add(error.field() + "\u0000" + error.code() + "\u0000" + error.message())) {
                errors.add(error);
            }
        }
        return errors;
    }

    /** One validator error, with its evaluation path as text. */
    record Problem(String pointer, String keyword, String message, String evaluationPath, String property) {

        static Problem of(Error error) {
            return new Problem(DefinitionSchema.pointer(error.getInstanceLocation().toString()), error.getKeyword(), error.getMessage(),
                    error.getEvaluationPath().toString(), error.getProperty());
        }

        FieldError toFieldError() {
            String code = "SCHEMA_" + keyword.replaceAll("([a-z])([A-Z])", "$1_$2").toUpperCase(Locale.ROOT);
            String at = pointer;
            String text = message;
            if (("additionalProperties".equals(keyword) || "unevaluatedProperties".equals(keyword)) && property != null) {
                at = pointer + "/" + DefinitionText.escape(property);
                text = "'" + property + "' is not a known property here.";
            } else if ("oneOf".equals(keyword)) {
                text = "does not match any of the allowed forms";
            }
            return new FieldError(at, code, text);
        }
    }

    /**
     * Drops the errors of {@code oneOf} alternatives that do not apply. Outer {@code oneOf} failures are
     * handled first; when exactly one alternative remains, its errors replace the {@code oneOf} error
     * and are reduced again for nested alternatives.
     */
    static List<Problem> reduce(List<Problem> problems) {
        List<Problem> current = new ArrayList<>(problems);
        Set<String> handled = new HashSet<>();
        while (true) {
            Problem oneOf = current.stream()
                    .filter(p -> "oneOf".equals(p.keyword()) && !handled.contains(p.evaluationPath()))
                    .min((a, b) -> Integer.compare(a.evaluationPath().length(), b.evaluationPath().length()))
                    .orElse(null);
            if (oneOf == null) {
                return current;
            }
            handled.add(oneOf.evaluationPath());
            String prefix = oneOf.evaluationPath() + "/";
            Map<Integer, List<Problem>> branches = new TreeMap<>();
            for (Problem p : current) {
                if (p.evaluationPath().startsWith(prefix)) {
                    Matcher m = BRANCH.matcher(p.evaluationPath().substring(prefix.length()));
                    if (m.lookingAt()) {
                        branches.computeIfAbsent(Integer.parseInt(m.group(1)), k -> new ArrayList<>()).add(p);
                    }
                }
            }
            Set<Integer> candidates = new LinkedHashSet<>(branches.keySet());
            candidates.removeIf(k -> hasTopLevel(branches.get(k), oneOf, prefix + k, "const"));
            if (candidates.size() > 1) {
                Set<Integer> withoutRequired = new LinkedHashSet<>(candidates);
                withoutRequired.removeIf(k -> hasTopLevel(branches.get(k), oneOf, prefix + k, "required"));
                if (!withoutRequired.isEmpty()) {
                    candidates = withoutRequired;
                }
            }
            List<Problem> next = new ArrayList<>();
            if (candidates.size() == 1) {
                int kept = candidates.iterator().next();
                for (Problem p : current) {
                    if (p == oneOf) {
                        continue;
                    }
                    Integer branch = branchOf(branches, p);
                    if (branch == null || branch == kept) {
                        next.add(p);
                    }
                }
            } else {
                for (Problem p : current) {
                    if (branchOf(branches, p) == null) {
                        next.add(p);
                    }
                }
            }
            current = next;
        }
    }

    private static Integer branchOf(Map<Integer, List<Problem>> branches, Problem problem) {
        for (Map.Entry<Integer, List<Problem>> entry : branches.entrySet()) {
            for (Problem p : entry.getValue()) {
                if (p == problem) {
                    return entry.getKey();
                }
            }
        }
        return null;
    }

    /**
     * Whether an alternative failed a discriminating check at its own level: a {@code const} on a
     * direct property (the node {@code type}) or a {@code required} on the object itself, outside any
     * nested {@code oneOf}.
     */
    private static boolean hasTopLevel(List<Problem> branch, Problem oneOf, String branchPath, String keyword) {
        for (Problem p : branch) {
            if (!keyword.equals(p.keyword())) {
                continue;
            }
            String rest = p.evaluationPath().substring(branchPath.length());
            if (rest.contains("/oneOf/")) {
                continue;
            }
            boolean ownLevel = "required".equals(keyword) ? p.pointer().equals(oneOf.pointer())
                    : isDirectChild(oneOf.pointer(), p.pointer());
            if (ownLevel) {
                return true;
            }
        }
        return false;
    }

    private static boolean isDirectChild(String parent, String child) {
        return child.startsWith(parent + "/") && child.indexOf('/', parent.length() + 1) < 0;
    }

    /** The validator's instance location as a JSON Pointer: {@code $.nodes[0].type} becomes {@code /nodes/0/type}. */
    static String pointer(String location) {
        if (location.startsWith("/") || location.isEmpty()) {
            return location;
        }
        StringBuilder out = new StringBuilder();
        String rest = location.startsWith("$") ? location.substring(1) : location;
        Matcher m = Pattern.compile("\\.([^.\\[]+)|\\[(\\d+)]|\\['((?:[^'\\\\]|\\\\.)*)']").matcher(rest);
        while (m.find()) {
            String part = m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3);
            out.append('/').append(DefinitionText.escape(part));
        }
        return out.toString();
    }
}
