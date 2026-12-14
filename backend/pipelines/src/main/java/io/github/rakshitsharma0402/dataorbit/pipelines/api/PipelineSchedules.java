package io.github.rakshitsharma0402.dataorbit.pipelines.api;

import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleView;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PipelineId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.util.List;

/** The schedules of a pipeline's active version (#116). */
public interface PipelineSchedules {

    /**
     * The current schedules, in definition order, with their next and last fire. Permission
     * {@code pipeline.read}.
     *
     * @throws PipelineException {@link PipelineErrors#PIPELINE_NOT_FOUND}
     */
    List<ScheduleView> schedules(WorkspaceContext context, PipelineId pipelineId);
}
