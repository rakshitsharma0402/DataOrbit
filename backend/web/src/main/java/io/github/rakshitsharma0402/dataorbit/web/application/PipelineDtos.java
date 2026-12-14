package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.execution.api.JobState;
import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleState;
import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleView;
import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineGraphView;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineRunView;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineVersionView;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineView;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.RunStepView;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.RunTrigger;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.StepState;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.ValidationResult;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Request and response bodies of the pipeline endpoints (specification 06). */
public final class PipelineDtos {

    private PipelineDtos() {
    }

    /**
     * A definition to create, publish or check. {@code format} is YAML (the default) or JSON;
     * {@code draft} stores a version without making it active, and only a draft may be invalid.
     */
    public record DefinitionRequest(String format, String definition, Boolean draft) {
    }

    /** A pipeline; {@code activeVersionNumber} is null while it has only drafts. */
    public record Pipeline(String pipelineId, String name, String description, String activeVersionId,
            Integer activeVersionNumber, int latestVersionNumber, String createdAt, String updatedAt) {

        static Pipeline of(PipelineView view) {
            return new Pipeline(view.pipelineId().toString(), view.name(), view.description(),
                    view.activeVersionId() == null ? null : view.activeVersionId().toString(),
                    view.activeVersionNumber(), view.latestVersionNumber(), view.createdAt().toString(),
                    view.updatedAt().toString());
        }
    }

    /** One problem of a definition: the JSON Pointer of what to fix, a stable code and a message. */
    public record DefinitionError(String field, String code, String message) {

        static List<DefinitionError> of(List<FieldError> errors) {
            return errors.stream().map(e -> new DefinitionError(e.field(), e.code(), e.message())).toList();
        }
    }

    /** An input alias of the graph; {@code version} is null for the latest version. */
    public record GraphInput(String alias, String asset, Integer version) {
    }

    /** An output alias of the graph. */
    public record GraphOutput(String alias, String asset, String format) {
    }

    /** A node of the graph: {@code type} sql, transform, quality or write; {@code output} for write nodes. */
    public record GraphNode(String id, String type, String summary, String output) {
    }

    /** An edge: {@code data} for an input, false for an ordering-only dependsOn. */
    public record GraphEdge(String from, String to, boolean data) {
    }

    /** The read-only graph drawn from the stored definition, with the plan order of its nodes. */
    public record Graph(List<GraphInput> inputs, List<GraphOutput> outputs, List<GraphNode> nodes,
            List<GraphEdge> edges, List<String> plan) {

        static Graph of(PipelineGraphView view) {
            if (view == null) {
                return null;
            }
            return new Graph(view.inputs().stream().map(i -> new GraphInput(i.alias(), i.asset(), i.version())).toList(),
                    view.outputs().stream().map(o -> new GraphOutput(o.alias(), o.asset(), o.format())).toList(),
                    view.nodes().stream().map(n -> new GraphNode(n.id(), n.type(), n.summary(), n.output())).toList(),
                    view.edges().stream().map(e -> new GraphEdge(e.from(), e.to(), e.data())).toList(), view.plan());
        }
    }

    /**
     * A pipeline version. {@code validationState} VALID or INVALID (an invalid draft, with its
     * {@code validationErrors}); {@code canonical} is the JSON form runs use.
     */
    public record PipelineVersion(String versionId, String pipelineId, int versionNumber, String sourceFormat,
            String source, String canonical, int schemaVersion, String sha256, String validationState,
            List<DefinitionError> validationErrors, Graph graph, boolean active, String createdBy, String createdAt) {

        static PipelineVersion of(PipelineVersionView view) {
            return new PipelineVersion(view.versionId().toString(), view.pipelineId().toString(),
                    view.versionNumber(), view.sourceFormat().name(), view.sourceText(), view.canonical(),
                    view.schemaVersion(), view.sha256(), view.validationState().name(),
                    DefinitionError.of(view.validationErrors()), Graph.of(view.graph()), view.active(),
                    view.createdBy() == null ? null : view.createdBy().toString(), view.createdAt().toString());
        }
    }

    /** The result of checking a definition without storing it. */
    public record DefinitionCheck(boolean valid, String name, String sha256, List<DefinitionError> errors,
            Graph graph) {

        static DefinitionCheck of(ValidationResult result) {
            return new DefinitionCheck(result.valid(), result.name(), result.sha256(),
                    DefinitionError.of(result.errors()), Graph.of(result.graph()));
        }
    }

    /** A run request: the version to run (the active one when null) and parameter values by name. */
    public record RunRequestBody(Integer versionNumber, Map<String, Object> parameters) {
    }

    /** The result of one rule of a quality node; never contains data values. */
    public record RunQualityRule(String rule, String column, String status, long failingCount, List<Long> failingLines) {
    }

    /**
     * One node of a run. {@code outputVersionId} is the version a write node wrote; it is registered only
     * when the run succeeds.
     */
    public record RunStep(String nodeId, String type, int position, StepState state, int attempts, Instant startedAt,
            Instant finishedAt, Long rowCount, String outputAlias, String outputAssetId, String outputVersionId,
            String qualityOutcome, List<RunQualityRule> qualityRules, String failureCode, String safeDiagnostic) {

        static RunStep of(RunStepView view) {
            return new RunStep(view.nodeId(), view.nodeType(), view.position(), view.state(), view.attempts(),
                    view.startedAt(), view.finishedAt(), view.rowCount(), view.outputAlias(),
                    view.outputAssetId() == null ? null : view.outputAssetId().toString(),
                    view.outputVersionId() == null ? null : view.outputVersionId().toString(), view.qualityOutcome(),
                    view.qualityRules().stream().map(r -> new RunQualityRule(r.rule(), r.column(), r.status(),
                            r.failingCount(), r.failingLines())).toList(),
                    view.failureCode(), view.safeDiagnostic());
        }
    }

    /**
     * A pipeline run: its job's state and step, the version, trigger, parameters and the input versions
     * it was planned with. {@code steps} is empty in lists.
     */
    public record PipelineRun(String runId, String pipelineId, String pipelineVersionId, int versionNumber,
            JobState state, String step, RunTrigger trigger, String scheduleId, Map<String, Object> parameters,
            Map<String, String> inputVersions, String failureCode, String safeDiagnostic, String createdBy,
            Instant createdAt, Instant updatedAt, Instant finishedAt, List<RunStep> steps) {

        static PipelineRun of(PipelineRunView view) {
            Map<String, String> inputs = new java.util.TreeMap<>();
            view.inputVersions().forEach((alias, id) -> inputs.put(alias, id.toString()));
            return new PipelineRun(view.runId().toString(), view.pipelineId().toString(),
                    view.pipelineVersionId().toString(), view.versionNumber(), view.state(), view.step(),
                    view.trigger(), view.scheduleId() == null ? null : view.scheduleId().toString(),
                    new java.util.TreeMap<>(view.parameters()), inputs, view.failureCode(), view.safeDiagnostic(),
                    view.createdBy() == null ? null : view.createdBy().toString(), view.createdAt(), view.updatedAt(),
                    view.finishedAt(), view.steps().stream().map(RunStep::of).toList());
        }
    }

    /**
     * A schedule of the active version: {@code type} {@code CRON} (with {@code cron} and {@code timeZone})
     * or {@code ONCE} (with {@code at}); {@code lastOutcome} {@code STARTED} with the run it started, or
     * {@code NOT_STARTED} with {@code lastFailureCode}.
     */
    public record PipelineSchedule(String scheduleId, String type, String cron, String timeZone, Instant at,
            Map<String, Object> parameters, ScheduleState state, Instant nextFireAt, Instant lastFiredAt,
            String lastOutcome, String lastRunId, String lastFailureCode) {

        private static final tools.jackson.databind.json.JsonMapper JSON =
                tools.jackson.databind.json.JsonMapper.builder().build();

        static PipelineSchedule of(ScheduleView view) {
            Map<String, Object> parameters = new java.util.TreeMap<>();
            JSON.readTree(view.parametersJson()).properties().forEach(e -> parameters.put(e.getKey(),
                    JSON.convertValue(e.getValue(), Object.class)));
            return new PipelineSchedule(view.scheduleId().toString(), view.once() ? "ONCE" : "CRON", view.cron(),
                    view.once() ? null : view.timeZone(), view.runAt(), parameters, view.state(), view.nextFireAt(),
                    view.lastFiredAt(), view.lastOutcome(), view.lastJobId() == null ? null : view.lastJobId().toString(),
                    view.lastFailureCode());
        }
    }
}
