package io.github.rakshitsharma0402.dataorbit.pipelines.application;

import io.github.rakshitsharma0402.dataorbit.execution.api.JobCommands;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobException;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobQueries;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobState;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobView;
import io.github.rakshitsharma0402.dataorbit.execution.api.NewJob;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PipelineId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineErrors;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineException;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineFieldException;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineRunView;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineRuns;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineView;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.RunRequest;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.RunStepView;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.RunTrigger;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.StepState;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.ValidationState;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.PipelineRepository.StoredVersion;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineDefinition;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineDefinition.Node;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.RunParameters;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Pipeline runs (specification 02, section 2.7). A run request is checked and planned outside any
 * transaction; one short transaction then creates the {@code PIPELINE_RUN} job (subject: the pipeline,
 * so a pipeline has at most one active run) with the version, parameters and input versions it was
 * planned with, and writes the outbox event.
 */
public final class PipelineRunService implements PipelineRuns {

    /** Job parameter keys. */
    static final String VERSION_ID = "pipelineVersionId";
    static final String VERSION_NUMBER = "versionNumber";
    static final String TRIGGER = "trigger";
    static final String SCHEDULE_ID = "scheduleId";
    static final String PARAMETERS = "parameters";
    static final String INPUTS = "inputs";
    /** The job parameters must stay within execution's 16 KiB limit; this leaves room for the rest. */
    private static final int MAX_PARAMETERS_JSON = 12 * 1024;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final PipelineRepository pipelines;
    private final RunStepRepository steps;
    private final RunPlanner planner;
    private final JobCommands jobs;
    private final JobQueries jobQueries;
    private final DomainEventPublisher events;
    private final AccessControl access;
    private final TransactionOperations transactions;
    private final Clock clock;

    public PipelineRunService(PipelineRepository pipelines, RunStepRepository steps, RunPlanner planner,
            JobCommands jobs, JobQueries jobQueries, DomainEventPublisher events, AccessControl access,
            TransactionOperations transactions, Clock clock) {
        this.pipelines = Objects.requireNonNull(pipelines, "pipelines");
        this.steps = Objects.requireNonNull(steps, "steps");
        this.planner = Objects.requireNonNull(planner, "planner");
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.jobQueries = Objects.requireNonNull(jobQueries, "jobQueries");
        this.events = Objects.requireNonNull(events, "events");
        this.access = Objects.requireNonNull(access, "access");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public PipelineRunView run(WorkspaceContext context, PipelineId pipelineId, RunRequest request) {
        access.require(context, Permission.PIPELINE_RUN);
        return start(context, pipelineId, request, RunTrigger.MANUAL, null);
    }

    /**
     * Starts a run for a trigger other than a person's request, such as a schedule (#116). The caller
     * has checked what the trigger needs.
     */
    public PipelineRunView start(WorkspaceContext context, PipelineId pipelineId, RunRequest request, RunTrigger trigger,
            UUID scheduleId) {
        return start(context, pipelineId, request, trigger, scheduleId, job -> true);
    }

    /**
     * As {@link #start(WorkspaceContext, PipelineId, RunRequest, RunTrigger, UUID)}, with a fence that
     * runs inside the transaction creating the job: when it answers false (a schedule's slot was taken
     * meanwhile), nothing is committed and {@link ScheduleSuperseded} is thrown.
     */
    public PipelineRunView start(WorkspaceContext context, PipelineId pipelineId, RunRequest request, RunTrigger trigger,
            UUID scheduleId, java.util.function.Predicate<JobId> fence) {
        Objects.requireNonNull(request, "request");
        PipelineView pipeline = pipelines.find(context.workspaceId(), pipelineId).orElseThrow(PipelineService::notFound);
        StoredVersion version = request.versionNumber() == null
                ? (pipeline.activeVersionId() == null ? null
                        : pipelines.version(context.workspaceId(), pipeline.activeVersionId()).orElse(null))
                : pipelines.version(context.workspaceId(), pipelineId, request.versionNumber()).orElse(null);
        if (version == null) {
            throw PipelineService.versionNotFound();
        }
        if (version.validationState() != ValidationState.VALID) {
            throw new PipelineException(PipelineErrors.PIPELINE_VERSION_INVALID,
                    "Only a valid pipeline version can run.", null);
        }
        PipelineDefinition definition = PipelineService.definitionOf(version);
        RunParameters.Resolved parameters = RunParameters.resolve(definition, request.parameters());
        if (!parameters.errors().isEmpty()) {
            throw new PipelineFieldException(PipelineErrors.PIPELINE_PARAMETERS_INVALID,
                    "The run parameters are invalid.", parameters.errors());
        }
        String parametersJson = JSON.writeValueAsString(parameters.values());
        if (parametersJson.length() > MAX_PARAMETERS_JSON) {
            throw new PipelineFieldException(PipelineErrors.PIPELINE_PARAMETERS_INVALID, "The run parameters are invalid.",
                    List.of(new FieldError("/parameters", RunParameters.TOO_LONG, "The parameter values are too long.")));
        }
        RunPlanner.Result planned = planner.plan(context, version,
                RunParameters.bindings(definition, parameters.values()));
        if (!planned.errors().isEmpty()) {
            throw new PipelineFieldException(PipelineErrors.PIPELINE_PLAN_INVALID, "The run cannot be planned.",
                    planned.errors());
        }
        ObjectNode inputs = JSON.createObjectNode();
        planned.plan().inputs().forEach((alias, v) -> inputs.put(alias, v.versionId().value().toString()));
        Map<String, String> jobParameters = new LinkedHashMap<>();
        jobParameters.put(VERSION_ID, version.versionId().toString());
        jobParameters.put(VERSION_NUMBER, Integer.toString(version.versionNumber()));
        jobParameters.put(TRIGGER, trigger.name());
        if (scheduleId != null) {
            jobParameters.put(SCHEDULE_ID, scheduleId.toString());
        }
        jobParameters.put(PARAMETERS, parametersJson);
        jobParameters.put(INPUTS, JSON.writeValueAsString(inputs));
        JobId jobId = transactions.execute(status -> {
            JobId created = jobs.create(context, new NewJob(context.workspaceId(), JobKind.PIPELINE_RUN,
                    pipelineId.value(), jobParameters, scheduleId));
            if (!fence.test(created)) {
                throw new ScheduleSuperseded();
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("pipelineId", pipelineId.toString());
            data.put("pipelineVersionId", version.versionId().toString());
            data.put("versionNumber", version.versionNumber());
            data.put("jobId", created.toString());
            data.put("trigger", trigger.name());
            events.publish(DomainEvent.of("pipelines.run.requested", now(), context.workspaceId(), context.principal(),
                    context.correlationId(), new ResourceRef(PipelineException.PIPELINE, pipelineId.value()), data));
            return created;
        });
        return view(context, jobQueries.find(context, jobId), true);
    }

    /** The schedule's slot was taken or the schedule replaced while the run was being started. */
    public static final class ScheduleSuperseded extends RuntimeException {
        ScheduleSuperseded() {
            super("the schedule changed while its run was being started", null, false, false);
        }
    }

    @Override
    public Page<PipelineRunView> runs(WorkspaceContext context, PipelineId pipelineId, JobState state,
            Instant createdFrom, Instant createdTo, PageRequest page) {
        access.require(context, Permission.PIPELINE_READ);
        pipelines.find(context.workspaceId(), pipelineId).orElseThrow(PipelineService::notFound);
        return jobQueries.listFor(context, JobKind.PIPELINE_RUN, pipelineId.value(), state, createdFrom, createdTo, page)
                .map(job -> view(context, job, false));
    }

    @Override
    public PipelineRunView findRun(WorkspaceContext context, PipelineId pipelineId, JobId runId) {
        access.require(context, Permission.PIPELINE_READ);
        pipelines.find(context.workspaceId(), pipelineId).orElseThrow(PipelineService::notFound);
        JobView job;
        try {
            job = jobQueries.find(context, runId);
        } catch (JobException e) {
            throw runNotFound();
        }
        if (job.kind() != JobKind.PIPELINE_RUN || !job.subjectId().equals(pipelineId.value())) {
            throw runNotFound();
        }
        return view(context, job, true);
    }

    private PipelineRunView view(WorkspaceContext context, JobView job, boolean withSteps) {
        Map<String, String> p = job.parameters();
        UUID versionId = UUID.fromString(p.get(VERSION_ID));
        Map<String, Object> parameters = new TreeMap<>();
        for (Map.Entry<String, JsonNode> e : JSON.readTree(p.get(PARAMETERS)).properties()) {
            parameters.put(e.getKey(), io.github.rakshitsharma0402.dataorbit.pipelines.domain.Operations.value(e.getValue()));
        }
        Map<String, UUID> inputs = inputVersions(p);
        List<RunStepView> stepViews = List.of();
        if (withSteps) {
            stepViews = steps.steps(context.workspaceId(), job.jobId());
            if (stepViews.isEmpty()) {
                stepViews = pendingSteps(context, versionId);
            }
        }
        return new PipelineRunView(job.jobId(), new PipelineId(job.subjectId()), versionId,
                Integer.parseInt(p.get(VERSION_NUMBER)), job.state(), job.step(), RunTrigger.valueOf(p.get(TRIGGER)),
                p.containsKey(SCHEDULE_ID) ? UUID.fromString(p.get(SCHEDULE_ID)) : null, parameters, inputs,
                job.failureCode(), job.safeDiagnostic(), job.createdBy(), job.createdAt(), job.updatedAt(),
                job.finishedAt(), stepViews);
    }

    /** The steps of a run that has not started yet: every node {@code PENDING}, in plan order. */
    private List<RunStepView> pendingSteps(WorkspaceContext context, UUID versionId) {
        List<RunStepView> pending = new ArrayList<>();
        pipelines.version(context.workspaceId(), versionId).ifPresent(version -> {
            int position = 1;
            for (Node node : RunPlanner.order(PipelineService.definitionOf(version))) {
                pending.add(new RunStepView(node.id(), node.type().name().toLowerCase(java.util.Locale.ROOT), position++, StepState.PENDING,
                        0, null, null, null, null, null, null, null, List.of(), null, null));
            }
        });
        return pending;
    }

    static Map<String, UUID> inputVersions(Map<String, String> jobParameters) {
        Map<String, UUID> inputs = new TreeMap<>();
        for (Map.Entry<String, JsonNode> e : JSON.readTree(jobParameters.get(INPUTS)).properties()) {
            inputs.put(e.getKey(), UUID.fromString(e.getValue().asString()));
        }
        return inputs;
    }

    static PipelineException runNotFound() {
        return new PipelineException(PipelineErrors.PIPELINE_RUN_NOT_FOUND, "The pipeline run does not exist.", null);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
