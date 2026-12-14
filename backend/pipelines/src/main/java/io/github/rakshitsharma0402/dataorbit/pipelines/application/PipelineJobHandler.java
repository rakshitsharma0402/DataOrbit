package io.github.rakshitsharma0402.dataorbit.pipelines.application;

import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetCommands;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetType;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetVersionCommands;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogQueries;
import io.github.rakshitsharma0402.dataorbit.catalog.api.NewAsset;
import io.github.rakshitsharma0402.dataorbit.catalog.api.TierChoice;
import io.github.rakshitsharma0402.dataorbit.catalog.api.TierPolicy;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionRegistration;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobHandler;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobOutcome;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobRun;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobView;
import io.github.rakshitsharma0402.dataorbit.execution.api.Reconciliation;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormatProvider;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormats;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatException;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatOptions;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatReport;
import io.github.rakshitsharma0402.dataorbit.formats.api.RegisteredSchema;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaCommands;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageRecorder;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageRelation;
import io.github.rakshitsharma0402.dataorbit.lineage.api.NewLineageEdge;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineException;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.StepState;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.PipelineRepository.StoredVersion;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.RunPlanner.OutputTarget;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.RunPlanner.Plan;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.RunStepRepository.PlannedStep;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.RunStepRepository.WrittenOutput;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.Operations;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineDefinition;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineDefinition.Node;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineDefinition.NodeType;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineGraph;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.QualityRuleSpecs;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.RunParameters;
import io.github.rakshitsharma0402.dataorbit.processing.api.ExportedTable;
import io.github.rakshitsharma0402.dataorbit.processing.api.TransformationEngine;
import io.github.rakshitsharma0402.dataorbit.processing.api.TransformationException;
import io.github.rakshitsharma0402.dataorbit.processing.api.TransformationSession;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityEvaluation;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityOutcome;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityRuleChecks;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleDefinition;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleResult;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleType;
import io.github.rakshitsharma0402.dataorbit.storage.api.AssetVersionObject;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectCondition;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectEvidence;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedRemovalRequest;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The {@code PIPELINE_RUN} job (specification 02, section 2.7; specification 04). The run is planned
 * again with the input versions fixed at request time, then every node runs in plan order, each in
 * three regions: a short claim (job step and step row), the work on the transformation engine outside
 * any transaction, and a short step finalize (step row and outbox event). A node failure is retried
 * inside the attempt by the node's own retries; the job itself has one attempt. Write nodes write
 * their output to an attempt-keyed object; the job's single finalize transaction registers every
 * output version, its schema and its {@code DERIVED_FROM} lineage edges together with the job's T5, so
 * a run makes all its outputs visible or none, and at most one version per output.
 */
public final class PipelineJobHandler implements JobHandler {

    private static final Logger LOG = LoggerFactory.getLogger(PipelineJobHandler.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration POLL = Duration.ofMillis(100);

    private final PipelineRepository pipelines;
    private final RunStepRepository steps;
    private final RunPlanner planner;
    private final CatalogQueries catalog;
    private final AssetCommands assets;
    private final AssetVersionCommands versions;
    private final DataFormats formats;
    private final SchemaCommands schemas;
    private final LineageRecorder lineage;
    private final TransformationEngine engine;
    private final StorageService storage;
    private final TierPolicy tiers;
    private final DomainEventPublisher events;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final ScheduledExecutorService watchdog;

    public PipelineJobHandler(PipelineRepository pipelines, RunStepRepository steps, RunPlanner planner,
            CatalogQueries catalog, AssetCommands assets, AssetVersionCommands versions, DataFormats formats,
            SchemaCommands schemas, LineageRecorder lineage, TransformationEngine engine, StorageService storage,
            TierPolicy tiers, DomainEventPublisher events, TransactionOperations transactions, Clock clock) {
        this.pipelines = Objects.requireNonNull(pipelines, "pipelines");
        this.steps = Objects.requireNonNull(steps, "steps");
        this.planner = Objects.requireNonNull(planner, "planner");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.assets = Objects.requireNonNull(assets, "assets");
        this.versions = Objects.requireNonNull(versions, "versions");
        this.formats = Objects.requireNonNull(formats, "formats");
        this.schemas = Objects.requireNonNull(schemas, "schemas");
        this.lineage = Objects.requireNonNull(lineage, "lineage");
        this.engine = Objects.requireNonNull(engine, "engine");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.tiers = Objects.requireNonNull(tiers, "tiers");
        this.events = Objects.requireNonNull(events, "events");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.watchdog = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "pipeline-node-watchdog");
            thread.setDaemon(true);
            return thread;
        });
    }

    @Override
    public JobKind kind() {
        return JobKind.PIPELINE_RUN;
    }

    // ---- identifiers of an attempt's outputs ----

    /** The version ID an attempt gives an output: the same attempt and alias always give the same ID. */
    public static UUID outputVersionId(UUID attemptKey, String alias) {
        return UUID.nameUUIDFromBytes(("dataorbit-pipeline-output:" + attemptKey + ":" + alias)
                .getBytes(StandardCharsets.UTF_8));
    }

    /** The asset ID an attempt gives an output asset that does not exist yet. */
    public static UUID newAssetId(UUID attemptKey, String alias) {
        return UUID.nameUUIDFromBytes(("dataorbit-pipeline-asset:" + attemptKey + ":" + alias)
                .getBytes(StandardCharsets.UTF_8));
    }

    // ---- running ----

    @Override
    public JobOutcome run(JobRun run) {
        WorkspaceContext context = run.context();
        JobView job = run.job();
        UUID versionId;
        Map<String, UUID> inputVersions;
        JsonNode parameterValues;
        try {
            versionId = UUID.fromString(job.parameters().get(PipelineRunService.VERSION_ID));
            inputVersions = PipelineRunService.inputVersions(job.parameters());
            parameterValues = JSON.readTree(job.parameters().get(PipelineRunService.PARAMETERS));
        } catch (RuntimeException e) {
            return JobOutcome.failed("PIPELINE_RUN_INVALID", "The run's parameters are not readable.", false);
        }
        Optional<StoredVersion> version = pipelines.version(context.workspaceId(), versionId);
        if (version.isEmpty()) {
            return JobOutcome.failed("PIPELINE_VERSION_NOT_FOUND", "The pipeline version does not exist.", false);
        }
        PipelineDefinition definition = PipelineService.definitionOf(version.get());
        Map<String, Object> bindings;
        try {
            bindings = RunParameters.bindings(definition, parameterValues);
        } catch (RuntimeException e) {
            return JobOutcome.failed("PIPELINE_RUN_INVALID", "The run's parameters are not readable.", false);
        }
        RunPlanner.Result planned = planner.replan(context, definition, inputVersions, bindings);
        if (!planned.errors().isEmpty()) {
            return JobOutcome.failed("PIPELINE_PLAN_INVALID", planned.errors().getFirst().message(), false);
        }
        Plan plan = planned.plan();
        List<PlannedStep> planned_steps = new ArrayList<>();
        int position = 1;
        for (Node node : plan.order()) {
            planned_steps.add(new PlannedStep(node.id(), typeName(node.type()), position++));
        }
        steps.prepare(context.workspaceId(), job.jobId(), versionId, run.attempt(), planned_steps);
        return new Execution(run, versionId, definition, plan, bindings).run();
    }

    static String typeName(NodeType type) {
        return type.name().toLowerCase(Locale.ROOT);
    }

    /** Why a node attempt failed, with what to do about it. */
    private static final class NodeFailure extends Exception {
        final String code;
        final boolean retryable;
        final boolean uncertain;

        NodeFailure(String code, String safeMessage, boolean retryable, boolean uncertain) {
            super(safeMessage, null, false, false);
            this.code = code;
            this.retryable = retryable;
            this.uncertain = uncertain;
        }
    }

    /** A stop (cancel, run timeout or shutdown) reached the node. */
    private static final class Stopped extends IOException {
        Stopped() {
            super("stopped");
        }
    }

    /** An output written by a write node, waiting for the finalize. */
    private record Written(Node node, OutputTarget target, AssetId assetId, AssetVersionId versionId,
            ObjectWriteResult result, FormatReport report, DataFormatProvider provider, FormatOptions options,
            TierChoice tier) {
    }

    /** One attempt of one run. */
    private final class Execution {
        private final JobRun run;
        private final WorkspaceContext context;
        private final JobId jobId;
        private final UUID versionId;
        private final PipelineDefinition definition;
        private final Plan plan;
        private final Map<String, Object> bindings;
        private final Set<String> loaded = new HashSet<>();
        private final List<Written> written = new ArrayList<>();
        private volatile Instant nodeDeadline;
        private volatile boolean nodeTimedOut;
        private volatile TransformationSession session;

        Execution(JobRun run, UUID versionId, PipelineDefinition definition, Plan plan, Map<String, Object> bindings) {
            this.run = run;
            this.context = run.context();
            this.jobId = run.job().jobId();
            this.versionId = versionId;
            this.definition = definition;
            this.plan = plan;
            this.bindings = bindings;
        }

        JobOutcome run() {
            ScheduledFuture<?> watch = watchdog.scheduleWithFixedDelay(this::watch, POLL.toMillis(), POLL.toMillis(),
                    TimeUnit.MILLISECONDS);
            try (TransformationSession opened = engine.open()) {
                session = opened;
                for (Node node : plan.order()) {
                    if (run.stopRequested().isPresent() || !run.step(node.id())) {
                        return stop();
                    }
                    Optional<JobOutcome> ended = runNode(node);
                    if (ended.isPresent()) {
                        return ended.get();
                    }
                }
            } catch (IOException e) {
                LOG.info("A pipeline run could not use the transformation engine: {}", e.getClass().getSimpleName());
                return endFailed("ENGINE_UNAVAILABLE", "The transformation engine could not be used.", true);
            } finally {
                watch.cancel(false);
                session = null;
            }
            if (run.stopRequested().isPresent()) {
                return stop();
            }
            List<Written> outputs = List.copyOf(written);
            return JobOutcome.succeeded(() -> finalizeRun(outputs), () -> removeAll(outputs));
        }

        /** Interrupts the engine when the run must stop or the node passed its timeout. */
        private void watch() {
            TransformationSession current = session;
            if (current == null) {
                return;
            }
            Instant deadline = nodeDeadline;
            boolean late = deadline != null && clock.instant().isAfter(deadline);
            if (late) {
                nodeTimedOut = true;
            }
            if (late || run.stopRequested().isPresent()) {
                current.interrupt();
            }
        }

        private boolean stopping() {
            return nodeTimedOut || run.stopRequested().isPresent();
        }

        /** Runs a node with its retries; empty when it succeeded, otherwise how the attempt ends. */
        private Optional<JobOutcome> runNode(Node node) {
            int max = node.retries() == null ? 1 : node.retries().maxAttempts();
            for (int attempt = 1; ; attempt++) {
                steps.started(jobId, node.id(), attempt, now());
                nodeTimedOut = false;
                nodeDeadline = node.timeout() == null ? null : clock.instant().plus(node.timeout());
                NodeFailure failure;
                try {
                    Long rows = execute(node);
                    nodeDeadline = null;
                    finishStep(node, rows);
                    return Optional.empty();
                } catch (Stopped e) {
                    failure = nodeTimedOut && run.stopRequested().isEmpty()
                            ? new NodeFailure("NODE_TIMED_OUT", "The node passed its timeout.", true, false) : null;
                } catch (TransformationException e) {
                    if (run.stopRequested().isPresent()) {
                        failure = null;
                    } else if (nodeTimedOut) {
                        failure = new NodeFailure("NODE_TIMED_OUT", "The node passed its timeout.", true, false);
                    } else {
                        failure = new NodeFailure(e.code().name(), e.getMessage(), e.code().retryable(), false);
                    }
                } catch (NodeFailure e) {
                    failure = e;
                } catch (IOException e) {
                    LOG.info("A pipeline node could not read or write: {}", e.getClass().getSimpleName());
                    failure = new NodeFailure("NODE_IO_FAILED", "An input could not be read or an output written.",
                            true, false);
                } finally {
                    nodeDeadline = null;
                }
                if (failure == null) {
                    return Optional.of(stop());
                }
                if (failure.uncertain) {
                    failStep(node, failure);
                    return Optional.of(JobOutcome.uncertain(failure.code, failure.getMessage()));
                }
                if (!failure.retryable || attempt >= max) {
                    failStep(node, failure);
                    return Optional.of(endFailed("PIPELINE_NODE_FAILED",
                            cut("Node '" + node.id() + "' failed (" + failure.code + "): " + failure.getMessage()), false));
                }
                if (!pause(node.retries().backoff())) {
                    return Optional.of(stop());
                }
            }
        }

        /** Waits for a node retry's backoff; false when the run must stop instead. */
        private boolean pause(Duration backoff) {
            Instant until = clock.instant().plus(backoff == null ? Duration.ZERO : backoff);
            while (clock.instant().isBefore(until)) {
                if (run.stopRequested().isPresent()) {
                    return false;
                }
                try {
                    Thread.sleep(POLL.toMillis());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            return run.stopRequested().isEmpty();
        }

        /** The work of one node attempt, outside any transaction; returns its row count. */
        private Long execute(Node node) throws IOException, TransformationException, NodeFailure {
            for (String input : node.inputs()) {
                if (plan.inputs().containsKey(input) && !loaded.contains(input)) {
                    load(input);
                    loaded.add(input);
                }
            }
            return switch (node.type()) {
                case TRANSFORM -> {
                    session.apply(node.id(), node.inputs(), Operations.of(node.operation()));
                    yield session.rowCount(node.id());
                }
                case QUALITY -> quality(node);
                case WRITE -> write(node);
                case SQL -> {
                    session.sql(node.id(), node.inputs(), node.query(), bindings);
                    yield session.rowCount(node.id());
                }
            };
        }

        private void load(String alias) throws IOException, TransformationException, NodeFailure {
            VersionView version = plan.inputs().get(alias);
            DataFormatProvider provider = formats.find(version.formatId()).orElseThrow(
                    () -> new NodeFailure("FORMAT_NOT_SUPPORTED", "The format of input '" + alias + "' is not available.",
                            false, false));
            InputStream content = new VerifiedInput(storage.open(new StorageReadRequest(version.reference())).stream(),
                    version.sizeBytes(), version.sha256(), this::stopping);
            try {
                if ("parquet".equals(provider.formatId())) {
                    session.loadParquet(alias, content);
                } else {
                    session.loadRecords(alias, plan.inputColumns().get(alias),
                            provider.openReader(content, provider.options(version.formatOptions())));
                }
            } catch (InputChanged e) {
                throw new NodeFailure("INPUT_CHANGED", "The content of input '" + alias
                        + "' no longer matches its recorded size and checksum; nothing was removed.", false, true);
            } catch (FormatException e) {
                throw new NodeFailure("INPUT_UNREADABLE", "Input '" + alias + "' could not be read in its format.",
                        false, false);
            }
        }

        private Long quality(Node node) throws IOException, TransformationException, NodeFailure {
            String input = node.inputs().getFirst();
            QualityRuleSpecs.Result rules = QualityRuleSpecs.convert(node.rules(), node.pointer());
            List<RuleDefinition> definitions = rules.definitions();
            QualityEvaluation evaluation;
            try {
                evaluation = QualityRuleChecks.evaluate(UUID.nameUUIDFromBytes((versionId + ":" + node.id())
                        .getBytes(StandardCharsets.UTF_8)), definitions, session.read(input), this::stopping);
            } catch (QualityRuleChecks.Stopped e) {
                throw new Stopped();
            }
            ArrayNode results = JSON.createArrayNode();
            for (int i = 0; i < evaluation.results().size(); i++) {
                RuleResult result = evaluation.results().get(i);
                RuleDefinition rule = definitions.get(i);
                ObjectNode item = results.addObject();
                item.put("rule", ruleName(rule.type()));
                if (rule.column() != null) {
                    item.put("column", rule.column());
                }
                item.put("status", result.status().name());
                item.put("failingCount", result.failingCount());
                ArrayNode lines = item.putArray("failingLines");
                result.failingLines().forEach(lines::add);
            }
            QualityOutcome outcome = evaluation.outcome();
            steps.quality(jobId, node.id(), outcome.name(), JSON.writeValueAsString(results));
            if (node.blocking() && outcome != QualityOutcome.PASSED) {
                throw new NodeFailure("QUALITY_CHECK_FAILED", outcome == QualityOutcome.FAILED
                        ? "A blocking quality rule failed." : "A blocking quality rule could not be evaluated.",
                        false, false);
            }
            session.alias(node.id(), input);
            return evaluation.rowCount();
        }

        private Long write(Node node) throws IOException, TransformationException, NodeFailure {
            String input = node.inputs().getFirst();
            OutputTarget target = plan.outputs().get(node.output());
            DataFormatProvider provider = formats.find(target.formatId()).orElseThrow(
                    () -> new NodeFailure("FORMAT_NOT_SUPPORTED", "The output format is not available.", false, false));
            FormatOptions options = provider.options(Map.of());
            ExportedTable exported = session.export(input, target.formatId());
            FormatReport report;
            try (InputStream in = exported.open()) {
                report = provider.validate(in, options);
            }
            if (!report.valid() || report.schema().isEmpty()) {
                throw new NodeFailure("OUTPUT_INVALID", "The output could not be written as valid "
                        + target.formatId() + ".", false, false);
            }
            if (stopping()) {
                throw new Stopped();
            }
            AssetId assetId = target.existingAssetId() != null ? target.existingAssetId()
                    : new AssetId(newAssetId(run.attemptKey(), target.alias()));
            AssetVersionId outputVersion = new AssetVersionId(outputVersionId(run.attemptKey(), target.alias()));
            ObjectWriteResult result;
            try (InputStream in = exported.open()) {
                result = storage.write(new ObjectWriteRequest(new AssetVersionObject(context.workspaceId().value(),
                        assetId.value(), outputVersion.value()), Math.max(1, exported.sizeBytes())), in);
            }
            Written output = new Written(node, target, assetId, outputVersion, result, report, provider, options,
                    tiers.choose(result.sizeBytes()));
            written.add(output);
            steps.written(jobId, node.id(), new WrittenOutput(target.alias(), assetId.value(), outputVersion.value(),
                    result.sizeBytes(), result.sha256()));
            if (result.sizeBytes() != exported.sizeBytes()) {
                throw new NodeFailure("OUTPUT_SIZE_MISMATCH", "The stored output does not have the written size.",
                        false, false);
            }
            session.alias(node.id(), input);
            return report.records();
        }

        // ---- step bookkeeping, each a short transaction with its outbox event ----

        private void finishStep(Node node, Long rows) {
            transactions.executeWithoutResult(status -> {
                Instant now = now();
                steps.succeeded(jobId, node.id(), rows, now);
                Map<String, Object> data = stepData(node);
                if (rows != null) {
                    data.put("rows", rows);
                }
                publish("pipelines.step.completed", now, data);
            });
        }

        private void failStep(Node node, NodeFailure failure) {
            transactions.executeWithoutResult(status -> {
                Instant now = now();
                steps.failed(jobId, node.id(), failure.code, cut(failure.getMessage()), now);
                steps.finishOpen(jobId, List.of(StepState.PENDING), StepState.SKIPPED, now);
                Map<String, Object> data = stepData(node);
                data.put("failureCode", failure.code);
                publish("pipelines.step.failed", now, data);
            });
        }

        private Map<String, Object> stepData(Node node) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("jobId", jobId.toString());
            data.put("pipelineVersionId", versionId.toString());
            data.put("nodeId", node.id());
            data.put("nodeType", typeName(node.type()));
            return data;
        }

        // ---- ending ----

        /** Removes the attempt's outputs, then ends stopped, or uncertain when they could not be removed. */
        private JobOutcome stop() {
            Instant now = now();
            steps.finishOpen(jobId, List.of(StepState.RUNNING), StepState.CANCELLED, now);
            steps.finishOpen(jobId, List.of(StepState.PENDING), StepState.SKIPPED, now);
            return removeAll(written) ? JobOutcome.stopped()
                    : JobOutcome.uncertain("JOB_CANCEL_UNPROVEN", "A partial output could not be removed.");
        }

        private JobOutcome endFailed(String code, String diagnostic, boolean retryable) {
            steps.finishOpen(jobId, List.of(StepState.PENDING), StepState.SKIPPED, now());
            return removeAll(written) ? JobOutcome.failed(code, diagnostic, retryable)
                    : JobOutcome.uncertain("PIPELINE_OUTPUT_UNPROVEN",
                            "The run failed and an output it wrote could not be removed; it was kept.");
        }

        /** Runs inside the job's T5 transaction: outputs, schemas, lineage and the run event commit together. */
        private void finalizeRun(List<Written> outputs) {
            Instant now = now();
            List<Map<String, Object>> registered = new ArrayList<>();
            for (Written output : outputs) {
                if (output.target().existingAssetId() == null) {
                    if (catalog.findLiveAssetByName(context, output.target().assetName()).isPresent()) {
                        throw new IllegalStateException("another asset took the output's name before the run finished");
                    }
                    assets.register(context, new NewAsset(output.target().assetName(), AssetType.DATASET, null, null,
                            List.of(), output.assetId()));
                }
                RegisteredSchema schema = schemas.register(context, output.provider().formatId(),
                        output.report().schema().orElseThrow());
                ObjectWriteResult result = output.result();
                VersionView version = versions.register(context, output.assetId(), new VersionRegistration(
                        output.versionId(), result.reference(), result.sizeBytes(), result.sha256(),
                        output.tier().tier(), output.tier().policyId(), output.tier().policyRevision(),
                        output.provider().formatId(), output.options().values(), schema.schemaId(), jobId));
                if (version.versionNumber() > 1) {
                    VersionView previous = catalog.findVersion(context, output.assetId(), version.versionNumber() - 1);
                    if (previous.schemaId() != null) {
                        schemas.recordChange(context, output.assetId().value(), previous.versionId().value(),
                                previous.schemaId(), output.versionId().value(), schema.schemaId());
                    }
                }
                List<NewLineageEdge> edges = new ArrayList<>();
                Set<AssetVersionId> sources = new LinkedHashSet<>();
                for (String alias : PipelineGraph.sourceInputs(definition, output.node().id())) {
                    sources.add(plan.inputs().get(alias).versionId());
                }
                // Two aliases may read the same version: one edge per source version.
                for (AssetVersionId source : sources) {
                    edges.add(new NewLineageEdge(source, null, output.versionId(), jobId, LineageRelation.DERIVED_FROM,
                            versionId, output.node().id()));
                }
                if (!edges.isEmpty()) {
                    lineage.record(context, edges);
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("alias", output.target().alias());
                item.put("assetId", output.assetId().toString());
                item.put("versionId", output.versionId().toString());
                item.put("versionNumber", version.versionNumber());
                registered.add(item);
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("jobId", jobId.toString());
            data.put("pipelineVersionId", versionId.toString());
            data.put("outputs", registered);
            publish("pipelines.run.succeeded", now, data);
        }

        private void publish(String type, Instant now, Map<String, Object> data) {
            events.publish(DomainEvent.of(type, now, context.workspaceId(), context.principal(),
                    context.correlationId(), new ResourceRef(PipelineException.PIPELINE, run.job().subjectId()), data));
        }
    }

    private static String ruleName(RuleType type) {
        return switch (type) {
            case NOT_NULL -> "notNull";
            case UNIQUE -> "unique";
            case RANGE -> "range";
            case PATTERN -> "pattern";
            case ALLOWED_VALUES -> "allowedValues";
            case ROW_COUNT -> "rowCount";
        };
    }

    private boolean removeAll(List<Written> outputs) {
        boolean removed = true;
        for (Written output : outputs) {
            ObjectWriteResult result = output.result();
            removed &= removeOwn(result.reference(), result.sizeBytes(), result.sha256());
        }
        return removed;
    }

    /** Removes one of the attempt's own outputs with its measured evidence; true when it is gone. */
    private boolean removeOwn(StorageReference reference, long sizeBytes, String sha256) {
        try {
            storage.remove(new VerifiedRemovalRequest(reference, sizeBytes, sha256));
            return true;
        } catch (IOException | RuntimeException e) {
            LOG.warn("A pipeline output could not be removed: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    // ---- reconciliation ----

    /**
     * After a restart (or for a review), proves what the attempt left: no output version may be
     * registered, and every object at the attempt's output keys must be missing or exactly the output
     * its step recorded, which is then removed. An object at an output key without a matching record is
     * kept and the job waits for review.
     */
    @Override
    public Reconciliation reconcile(JobView job, int attempt, UUID attemptKey) {
        WorkspaceContext context = WorkspaceContext.system(job.workspaceId(), new CorrelationId(job.jobId().value()));
        try {
            UUID versionId = UUID.fromString(job.parameters().get(PipelineRunService.VERSION_ID));
            Optional<StoredVersion> version = pipelines.version(job.workspaceId(), versionId);
            if (version.isEmpty()) {
                return Reconciliation.uncertain("PIPELINE_VERSION_NOT_FOUND", "The pipeline version is missing.");
            }
            PipelineDefinition definition = PipelineService.definitionOf(version.get());
            String provider = provider(context, PipelineRunService.inputVersions(job.parameters()));
            for (Node node : definition.nodes()) {
                if (node.type() != NodeType.WRITE) {
                    continue;
                }
                String alias = node.output();
                AssetVersionId outputVersion = new AssetVersionId(outputVersionId(attemptKey, alias));
                if (catalog.findVersion(context, outputVersion).isPresent()) {
                    return Reconciliation.uncertain("JOB_OUTPUT_REGISTERED",
                            "An output version of the attempt is registered but the run did not finish.");
                }
                Optional<WrittenOutput> recorded = steps.written(job.jobId(), node.id(), attempt);
                Set<UUID> candidates = new LinkedHashSet<>();
                recorded.ifPresent(r -> candidates.add(r.assetId()));
                catalog.findLiveAssetByName(context, definition.outputs().get(alias).asset())
                        .ifPresent(a -> candidates.add(a.assetId().value()));
                candidates.add(newAssetId(attemptKey, alias));
                for (UUID assetId : candidates) {
                    StorageReference reference = new StorageReference(provider, new AssetVersionObject(
                            job.workspaceId().value(), assetId, outputVersion.value()).objectKey());
                    ObjectEvidence evidence = storage.inspectObject(new ObjectInspectionRequest(reference));
                    if (evidence.condition() == ObjectCondition.MISSING) {
                        continue;
                    }
                    boolean own = evidence.condition() == ObjectCondition.FINALIZED && recorded.isPresent()
                            && recorded.get().assetId().equals(assetId)
                            && Objects.equals(evidence.observedSizeBytes(), recorded.get().sizeBytes())
                            && recorded.get().sha256().equals(evidence.observedSha256());
                    if (!own || !removeOwn(reference, recorded.get().sizeBytes(), recorded.get().sha256())) {
                        return Reconciliation.uncertain("JOB_OUTPUT_UNPROVEN",
                                "An output of the attempt could not be proven to be its own; it was kept.");
                    }
                }
            }
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            steps.finishOpen(job.jobId(), List.of(StepState.RUNNING), StepState.INTERRUPTED, now);
            steps.finishOpen(job.jobId(), List.of(StepState.PENDING), StepState.SKIPPED, now);
            return Reconciliation.clean();
        } catch (IOException | RuntimeException e) {
            return Reconciliation.uncertain("RECONCILIATION_FAILED", "The evidence could not be read.");
        }
    }

    /** The storage provider of the run's inputs, which is where its outputs were written too. */
    private String provider(WorkspaceContext context, Map<String, UUID> inputs) {
        for (UUID id : inputs.values()) {
            Optional<VersionView> input = catalog.findVersion(context, new AssetVersionId(id));
            if (input.isPresent()) {
                return input.get().reference().provider();
            }
        }
        throw new IllegalStateException("no input version of the run is known");
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static String cut(String text) {
        return text.length() <= 1000 ? text : text.substring(0, 999) + "…";
    }

    /** The content of an input changed: its size or SHA-256 differs from the version's record. */
    private static final class InputChanged extends IOException {
        InputChanged() {
            super("the input does not match its recorded size and checksum");
        }
    }

    /**
     * Measures an input while it is read and compares it with its record at the end of the stream; stops
     * between chunks when the node must stop.
     */
    private static final class VerifiedInput extends FilterInputStream {
        private final long expectedSize;
        private final String expectedSha256;
        private final MessageDigest digest;
        private final java.util.function.BooleanSupplier stop;
        private long size;
        private boolean checked;

        VerifiedInput(InputStream in, long expectedSize, String expectedSha256, java.util.function.BooleanSupplier stop) {
            super(in);
            this.expectedSize = expectedSize;
            this.expectedSha256 = expectedSha256;
            this.stop = stop;
            try {
                this.digest = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b < 0) {
                end();
            } else {
                digest.update((byte) b);
                count(1);
            }
            return b;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int n = super.read(buffer, offset, length);
            if (n < 0) {
                end();
            } else {
                digest.update(buffer, offset, n);
                count(n);
            }
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            byte[] buffer = new byte[8192];
            long skipped = 0;
            while (skipped < n) {
                int read = read(buffer, 0, (int) Math.min(buffer.length, n - skipped));
                if (read < 0) {
                    break;
                }
                skipped += read;
            }
            return skipped;
        }

        @Override
        public boolean markSupported() {
            return false;
        }

        private void count(int n) throws IOException {
            if (stop.getAsBoolean()) {
                throw new Stopped();
            }
            size += n;
            if (size > expectedSize) {
                throw new InputChanged();
            }
        }

        private void end() throws IOException {
            if (checked) {
                return;
            }
            checked = true;
            if (size != expectedSize || !HexFormat.of().formatHex(digest.digest()).equals(expectedSha256)) {
                throw new InputChanged();
            }
        }
    }
}
