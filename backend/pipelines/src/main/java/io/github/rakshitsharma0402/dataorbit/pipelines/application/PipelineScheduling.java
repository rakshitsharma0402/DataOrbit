package io.github.rakshitsharma0402.dataorbit.pipelines.application;

import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.NewSchedule;
import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleCommands;
import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleFiring;
import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleHandler;
import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleQueries;
import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleView;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PipelineId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineRunView;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineSchedules;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineView;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.RunRequest;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.RunTrigger;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineDefinition;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Schedules of pipelines (#116; specification 06, section 2.2). When a version becomes active, its
 * schedules replace the pipeline's schedules in the same transaction. When a schedule is due, the
 * pipeline's active version runs with the schedule's parameter values as the system, and the job is
 * created in the transaction that moves the schedule past its slot.
 */
public final class PipelineScheduling implements PipelineService.PublishListener, ScheduleHandler, PipelineSchedules {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ScheduleCommands commands;
    private final ScheduleQueries queries;
    private final PipelineRepository pipelines;
    private final PipelineRunService runs;
    private final AccessControl access;

    public PipelineScheduling(ScheduleCommands commands, ScheduleQueries queries, PipelineRepository pipelines,
            PipelineRunService runs, AccessControl access) {
        this.commands = Objects.requireNonNull(commands, "commands");
        this.queries = Objects.requireNonNull(queries, "queries");
        this.pipelines = Objects.requireNonNull(pipelines, "pipelines");
        this.runs = Objects.requireNonNull(runs, "runs");
        this.access = Objects.requireNonNull(access, "access");
    }

    @Override
    public void activated(WorkspaceContext context, PipelineView pipeline, PipelineDefinition definition, Instant now) {
        List<NewSchedule> schedules = new ArrayList<>();
        for (int i = 0; i < definition.schedules().size(); i++) {
            PipelineDefinition.Schedule schedule = definition.schedules().get(i);
            String parameters = JSON.writeValueAsString(new TreeMap<>(schedule.parameters()));
            schedules.add(schedule.cron() != null
                    ? NewSchedule.cron(i, schedule.cron(), schedule.timeZone(), parameters)
                    : NewSchedule.once(i, schedule.at(), parameters));
        }
        commands.replace(context, JobKind.PIPELINE_RUN, pipeline.pipelineId().value(), schedules);
    }

    @Override
    public JobKind kind() {
        return JobKind.PIPELINE_RUN;
    }

    @Override
    public JobId fire(ScheduleFiring firing) {
        WorkspaceContext context = WorkspaceContext.system(firing.workspaceId(), CorrelationId.random());
        Map<String, Object> parameters = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> e : JSON.readTree(firing.parametersJson()).properties()) {
            parameters.put(e.getKey(), e.getValue());
        }
        PipelineRunView run = runs.start(context, new PipelineId(firing.subjectId()), new RunRequest(null, parameters),
                RunTrigger.SCHEDULE, firing.scheduleId(), firing::claim);
        return run.runId();
    }

    @Override
    public List<ScheduleView> schedules(WorkspaceContext context, PipelineId pipelineId) {
        access.require(context, Permission.PIPELINE_READ);
        pipelines.find(context.workspaceId(), pipelineId).orElseThrow(PipelineService::notFound);
        return queries.current(context.workspaceId(), JobKind.PIPELINE_RUN, pipelineId.value());
    }
}
