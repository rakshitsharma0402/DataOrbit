package io.github.rakshitsharma0402.dataorbit.pipelines.application;

import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetState;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetView;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogException;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogQueries;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionState;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionView;
import io.github.rakshitsharma0402.dataorbit.formats.api.RegisteredSchema;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaField;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaQueries;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.PipelineRepository.StoredVersion;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.Operations;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineDefinition;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineDefinition.Input;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineDefinition.Node;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineDefinition.NodeType;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineDefinition.Output;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineGraph;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.QualityRuleSpecs;
import io.github.rakshitsharma0402.dataorbit.processing.api.TableColumn;
import io.github.rakshitsharma0402.dataorbit.processing.api.TransformationEngine;
import io.github.rakshitsharma0402.dataorbit.processing.api.TransformationException;
import io.github.rakshitsharma0402.dataorbit.processing.api.TransformationSession;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;

/**
 * Plans a run (specification 06, section 4, run-time rules): every input resolves to one available
 * asset version with a known schema ({@code UNKNOWN_ASSET}), every output asset exists or may be
 * created, and every column a native operation or quality rule names exists ({@code COLUMN_UNKNOWN}).
 * Columns are checked by applying the operations to empty tables with the input schemas, so the check
 * is exactly what the engine will do with the data. A {@code sql} node's query runs on the empty tables
 * too, with the run's parameter values bound, so its columns are known to the nodes after it and a
 * column it names that does not exist is reported at {@code /query}.
 */
public final class RunPlanner {

    public static final String UNKNOWN_ASSET = "UNKNOWN_ASSET";
    public static final String COLUMN_UNKNOWN = "COLUMN_UNKNOWN";

    /** Where an output goes: an existing asset, or a new one with this name. */
    public record OutputTarget(String alias, String assetName, String formatId, AssetId existingAssetId) {
    }

    /** A planned run. */
    public record Plan(List<Node> order, Map<String, VersionView> inputs, Map<String, List<TableColumn>> inputColumns,
            Map<String, OutputTarget> outputs) {
    }

    /** Planning problems, each with the JSON Pointer of the definition part that caused it. */
    public record Result(Plan plan, List<FieldError> errors) {
        public Result {
            errors = List.copyOf(errors);
        }
    }

    private final CatalogQueries catalog;
    private final SchemaQueries schemas;
    private final TransformationEngine engine;

    public RunPlanner(CatalogQueries catalog, SchemaQueries schemas, TransformationEngine engine) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.schemas = Objects.requireNonNull(schemas, "schemas");
        this.engine = Objects.requireNonNull(engine, "engine");
    }

    /** Plans a new run: {@code latest} inputs resolve to the newest available version now. */
    public Result plan(WorkspaceContext context, StoredVersion version, Map<String, ?> parameters) {
        PipelineDefinition definition = PipelineService.definitionOf(version);
        return plan(context, definition, alias -> latestOrPinned(context, definition.inputs().get(alias)), parameters);
    }

    /** Plans a queued run again when it starts, with the input versions it was planned with. */
    public Result replan(WorkspaceContext context, PipelineDefinition definition, Map<String, UUID> inputVersions,
            Map<String, ?> parameters) {
        return plan(context, definition, alias -> {
            UUID id = inputVersions.get(alias);
            return id == null ? Optional.empty() : catalog.findVersion(context, new AssetVersionId(id))
                    .filter(v -> v.state() == VersionState.AVAILABLE);
        }, parameters);
    }

    private Result plan(WorkspaceContext context, PipelineDefinition definition,
            Function<String, Optional<VersionView>> resolve, Map<String, ?> parameters) {
        List<FieldError> errors = new ArrayList<>();
        Map<String, VersionView> inputs = new TreeMap<>();
        Map<String, List<TableColumn>> columns = new TreeMap<>();
        for (String alias : new TreeMap<>(definition.inputs()).keySet()) {
            Input input = definition.inputs().get(alias);
            String at = "/inputs/" + alias;
            Optional<VersionView> found = resolve.apply(alias);
            if (found.isEmpty()) {
                errors.add(new FieldError(at, UNKNOWN_ASSET, input.version() == null
                        ? "The asset '" + input.asset() + "' does not exist or has no available version."
                        : "The asset '" + input.asset() + "' has no available version " + input.version() + "."));
                continue;
            }
            VersionView version = found.get();
            Optional<RegisteredSchema> schema = version.schemaId() == null ? Optional.empty()
                    : schemas.find(context, version.schemaId());
            if (schema.isEmpty() || schema.get().schema().fields().isEmpty()) {
                errors.add(new FieldError(at, UNKNOWN_ASSET, "The version read for '" + alias + "' has no known schema."));
                continue;
            }
            List<TableColumn> fields = new ArrayList<>();
            for (SchemaField field : schema.get().schema().fields()) {
                fields.add(new TableColumn(field.name(), field.type()));
            }
            inputs.put(alias, version);
            columns.put(alias, fields);
        }
        Map<String, OutputTarget> outputs = new TreeMap<>();
        for (Map.Entry<String, Output> e : new TreeMap<>(definition.outputs()).entrySet()) {
            Output output = e.getValue();
            Optional<AssetView> asset = catalog.findLiveAssetByName(context, output.asset())
                    .filter(a -> a.state() == AssetState.ACTIVE);
            if (asset.isEmpty() && !output.createIfMissing()) {
                errors.add(new FieldError("/outputs/" + e.getKey(), UNKNOWN_ASSET,
                        "The asset '" + output.asset() + "' does not exist and createIfMissing is false."));
                continue;
            }
            outputs.put(e.getKey(), new OutputTarget(e.getKey(), output.asset(), output.format(),
                    asset.map(AssetView::assetId).orElse(null)));
        }
        List<Node> order = order(definition);
        if (errors.isEmpty()) {
            errors.addAll(columnProblems(order, columns, parameters));
        }
        return new Result(errors.isEmpty() ? new Plan(order, inputs, columns, outputs) : null, errors);
    }

    private Optional<VersionView> latestOrPinned(WorkspaceContext context, Input input) {
        Optional<AssetView> asset = catalog.findLiveAssetByName(context, input.asset())
                .filter(a -> a.state() == AssetState.ACTIVE);
        if (asset.isEmpty()) {
            return Optional.empty();
        }
        if (input.version() == null) {
            return catalog.latestVersion(context, asset.get().assetId()).filter(v -> v.state() == VersionState.AVAILABLE);
        }
        try {
            return Optional.of(catalog.findVersion(context, asset.get().assetId(), input.version()))
                    .filter(v -> v.state() == VersionState.AVAILABLE);
        } catch (CatalogException e) {
            return Optional.empty();
        }
    }

    /** The nodes in plan order (the definition is valid, so it has no cycle). */
    public static List<Node> order(PipelineDefinition definition) {
        Map<String, Node> byId = new HashMap<>();
        for (Node node : definition.nodes()) {
            byId.put(node.id(), node);
        }
        List<Node> order = new ArrayList<>();
        for (String id : PipelineGraph.order(definition).orElseThrow()) {
            order.add(byId.get(id));
        }
        return order;
    }

    private List<FieldError> columnProblems(List<Node> order, Map<String, List<TableColumn>> inputColumns,
            Map<String, ?> parameters) {
        List<FieldError> errors = new ArrayList<>();
        try (TransformationSession session = engine.open()) {
            java.util.Set<String> known = new java.util.HashSet<>();
            for (Map.Entry<String, List<TableColumn>> e : inputColumns.entrySet()) {
                session.createEmpty(e.getKey(), e.getValue());
                known.add(e.getKey());
            }
            for (Node node : order) {
                if (!known.containsAll(node.inputs())) {
                    continue;
                }
                try {
                    switch (node.type()) {
                        case TRANSFORM -> session.apply(node.id(), node.inputs(), Operations.of(node.operation()));
                        case QUALITY -> {
                            List<String> present = session.columns(node.inputs().getFirst()).stream()
                                    .map(TableColumn::name).toList();
                            for (QualityRuleSpecs.Converted rule : QualityRuleSpecs.convert(node.rules(), node.pointer())
                                    .rules()) {
                                String column = rule.definition().column();
                                if (column != null && !present.contains(column)) {
                                    errors.add(new FieldError(rule.pointer(), COLUMN_UNKNOWN,
                                            "The column '" + column + "' does not exist in '" + node.inputs().getFirst()
                                                    + "'."));
                                }
                            }
                            session.alias(node.id(), node.inputs().getFirst());
                        }
                        case WRITE -> session.alias(node.id(), node.inputs().getFirst());
                        case SQL -> session.sql(node.id(), node.inputs(), node.query(), parameters);
                    }
                    known.add(node.id());
                } catch (TransformationException e) {
                    String code = e.code() == TransformationException.Code.COLUMN_UNKNOWN ? COLUMN_UNKNOWN : e.code().name();
                    String part = node.type() == NodeType.SQL ? "/query" : "/operation";
                    errors.add(new FieldError(node.pointer() + part, code, e.getMessage()));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("the transformation engine could not be opened", e);
        } catch (TransformationException e) {
            throw new IllegalStateException("the input schemas could not be set up", e);
        }
        return errors;
    }
}
