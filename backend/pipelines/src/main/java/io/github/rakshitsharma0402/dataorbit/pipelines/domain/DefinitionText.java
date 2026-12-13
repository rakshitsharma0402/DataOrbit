package io.github.rakshitsharma0402.dataorbit.pipelines.domain;

import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.SourceFormat;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.snakeyaml.engine.v2.api.Load;
import org.snakeyaml.engine.v2.api.LoadSettings;
import org.snakeyaml.engine.v2.api.lowlevel.Parse;
import org.snakeyaml.engine.v2.events.AliasEvent;
import org.snakeyaml.engine.v2.events.CollectionStartEvent;
import org.snakeyaml.engine.v2.events.DocumentStartEvent;
import org.snakeyaml.engine.v2.events.Event;
import org.snakeyaml.engine.v2.events.MappingStartEvent;
import org.snakeyaml.engine.v2.events.NodeEvent;
import org.snakeyaml.engine.v2.events.ScalarEvent;
import org.snakeyaml.engine.v2.exceptions.DuplicateKeyException;
import org.snakeyaml.engine.v2.exceptions.Mark;
import org.snakeyaml.engine.v2.exceptions.MarkedYamlEngineException;
import org.snakeyaml.engine.v2.exceptions.YamlEngineException;
import org.snakeyaml.engine.v2.schema.CoreSchema;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Turns the text of a pipeline definition into one JSON value (specification 06, section 1, steps 1
 * and 2). JSON is read as RFC 8259 JSON with duplicate keys rejected. YAML is read with the YAML 1.2
 * core schema, so {@code yes}, {@code no}, {@code on} and {@code off} stay strings; duplicate keys,
 * anchors, aliases, merge keys and tags are rejected before any value is built, because an alias is the
 * usual way to make a small YAML text expand into a huge value.
 */
public final class DefinitionText {

    /** Specification 06, section 1: at most 256 KiB of text. */
    public static final int MAX_BYTES = 256 * 1024;

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private DefinitionText() {
    }

    /** The parsed value, or the problems that kept the text from parsing. */
    public record Parsed(JsonNode value, List<FieldError> errors) {

        public Parsed {
            errors = List.copyOf(errors);
            if ((value == null) == errors.isEmpty()) {
                throw new IllegalArgumentException("either a value or errors");
            }
        }

        static Parsed of(JsonNode value) {
            return new Parsed(value, List.of());
        }

        static Parsed error(String code, String message) {
            return new Parsed(null, List.of(new FieldError("", code, message)));
        }
    }

    public static Parsed parse(SourceFormat format, String text) {
        Objects.requireNonNull(format, "format");
        Objects.requireNonNull(text, "text");
        if (text.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            return Parsed.error("DEFINITION_TOO_LARGE", "A definition is at most 256 KiB of text.");
        }
        if (text.isBlank()) {
            return Parsed.error("DEFINITION_EMPTY", "The definition is empty.");
        }
        Parsed parsed = format == SourceFormat.JSON ? parseJson(text) : parseYaml(text);
        if (parsed.value() != null && !parsed.value().isObject()) {
            return Parsed.error("DEFINITION_NOT_AN_OBJECT", "A definition is an object (a mapping) at the top level.");
        }
        return parsed;
    }

    private static Parsed parseJson(String text) {
        try {
            return Parsed.of(JSON.readTree(text));
        } catch (JacksonException e) {
            String message = e.getOriginalMessage() == null ? "" : e.getOriginalMessage();
            String at = e.getLocation() == null ? "" : " (line " + e.getLocation().getLineNr() + ")";
            if (message.startsWith("Duplicate Object property") || message.contains("Duplicate field")) {
                return Parsed.error("DUPLICATE_KEY", "A key appears twice in the same object" + at + ".");
            }
            return Parsed.error("JSON_SYNTAX", "The text is not valid JSON" + at + ".");
        }
    }

    private static Parsed parseYaml(String text) {
        LoadSettings settings = LoadSettings.builder()
                .setSchema(new CoreSchema())
                .setAllowDuplicateKeys(false)
                .setMaxAliasesForCollections(0)
                .setAllowRecursiveKeys(false)
                .setCodePointLimit(MAX_BYTES)
                .setUseMarks(true)
                .build();
        try {
            List<FieldError> structure = checkEvents(new Parse(settings).parseString(text));
            if (!structure.isEmpty()) {
                return new Parsed(null, structure);
            }
            Object loaded = new Load(settings).loadFromString(text);
            List<FieldError> errors = new ArrayList<>();
            JsonNode value = toJson(loaded, "", errors);
            return errors.isEmpty() ? Parsed.of(value) : new Parsed(null, errors);
        } catch (DuplicateKeyException e) {
            return Parsed.error("DUPLICATE_KEY", "A key appears twice in the same mapping" + line(e) + ".");
        } catch (YamlEngineException e) {
            return Parsed.error("YAML_SYNTAX", "The text is not valid YAML" + line(e) + ".");
        }
    }

    /** Rejects what a pipeline never needs: anchors, aliases, tags, merge keys and more than one document. */
    private static List<FieldError> checkEvents(Iterable<Event> events) {
        List<FieldError> errors = new ArrayList<>();
        int documents = 0;
        // Whether the next scalar is a mapping key: tracked per open collection.
        List<Boolean> inMapping = new ArrayList<>();
        List<Boolean> expectKey = new ArrayList<>();
        for (Event event : events) {
            if (event instanceof DocumentStartEvent) {
                documents++;
                if (documents > 1) {
                    errors.add(new FieldError("", "YAML_MULTIPLE_DOCUMENTS",
                            "A definition is one YAML document" + line(event.getStartMark()) + "."));
                }
            }
            if (event instanceof AliasEvent) {
                errors.add(new FieldError("", "YAML_ALIAS",
                        "YAML aliases are not allowed" + line(event.getStartMark()) + "."));
                continue;
            }
            if (event instanceof NodeEvent node && node.getAnchor().isPresent()) {
                errors.add(new FieldError("", "YAML_ANCHOR",
                        "YAML anchors are not allowed" + line(event.getStartMark()) + "."));
            }
            Optional<String> tag = event instanceof ScalarEvent scalar ? scalar.getTag()
                    : event instanceof CollectionStartEvent collection ? collection.getTag() : Optional.empty();
            if (tag.isPresent()) {
                errors.add(new FieldError("", "YAML_TAG",
                        "YAML tags are not allowed" + line(event.getStartMark()) + "."));
            }
            boolean key = !inMapping.isEmpty() && inMapping.getLast() && expectKey.getLast();
            if (event instanceof ScalarEvent scalar && key && scalar.isPlain() && "<<".equals(scalar.getValue())) {
                errors.add(new FieldError("", "YAML_MERGE_KEY",
                        "YAML merge keys are not allowed" + line(event.getStartMark()) + "."));
            }
            switch (event.getEventId()) {
                case MappingStart, SequenceStart -> {
                    advance(inMapping, expectKey);
                    inMapping.add(event instanceof MappingStartEvent);
                    expectKey.add(true);
                }
                case MappingEnd, SequenceEnd -> {
                    inMapping.removeLast();
                    expectKey.removeLast();
                }
                case Scalar, Alias -> advance(inMapping, expectKey);
                default -> {
                    // stream and document boundaries change nothing
                }
            }
        }
        return errors;
    }

    /** A node was read inside the current collection: in a mapping, keys and values alternate. */
    private static void advance(List<Boolean> inMapping, List<Boolean> expectKey) {
        if (!inMapping.isEmpty() && inMapping.getLast()) {
            expectKey.set(expectKey.size() - 1, !expectKey.getLast());
        }
    }

    private static JsonNode toJson(Object value, String pointer, List<FieldError> errors) {
        return switch (value) {
            case null -> NODES.nullNode();
            case String text -> NODES.stringNode(text);
            case Boolean bool -> NODES.booleanNode(bool);
            case Integer number -> NODES.numberNode(number);
            case Long number -> NODES.numberNode(number);
            case BigInteger number -> NODES.numberNode(number);
            case Double number -> {
                if (number.isNaN() || number.isInfinite()) {
                    errors.add(new FieldError(pointer, "NUMBER_NOT_FINITE", "Numbers must be finite."));
                    yield NODES.nullNode();
                }
                yield NODES.numberNode(new BigDecimal(number.toString()));
            }
            case Map<?, ?> map -> {
                ObjectNode object = NODES.objectNode();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (!(entry.getKey() instanceof String key)) {
                        errors.add(new FieldError(pointer, "NON_STRING_KEY", "Mapping keys must be strings."));
                        continue;
                    }
                    object.set(key, toJson(entry.getValue(), pointer + "/" + escape(key), errors));
                }
                yield object;
            }
            case List<?> list -> {
                ArrayNode array = NODES.arrayNode();
                for (int i = 0; i < list.size(); i++) {
                    array.add(toJson(list.get(i), pointer + "/" + i, errors));
                }
                yield array;
            }
            default -> {
                errors.add(new FieldError(pointer, "UNSUPPORTED_VALUE", "The value is not a JSON value."));
                yield NODES.nullNode();
            }
        };
    }

    /** Escapes a key for a JSON Pointer (RFC 6901). */
    public static String escape(String key) {
        return key.replace("~", "~0").replace("/", "~1");
    }

    private static String line(YamlEngineException e) {
        return e instanceof MarkedYamlEngineException marked ? line(marked.getProblemMark()) : "";
    }

    private static String line(Optional<Mark> mark) {
        return mark.map(m -> " (line " + (m.getLine() + 1) + ")").orElse("");
    }
}
