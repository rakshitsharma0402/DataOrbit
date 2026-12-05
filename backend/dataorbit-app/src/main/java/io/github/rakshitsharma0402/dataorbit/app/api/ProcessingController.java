package io.github.rakshitsharma0402.dataorbit.app.api;

import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.github.rakshitsharma0402.dataorbit.status.JobState;
import io.github.rakshitsharma0402.dataorbit.workflow.ExecutionResult;
import io.github.rakshitsharma0402.dataorbit.workflow.WorkflowService;

/**
 * Execute over HTTP (handbook chapters 11 and 15). Synchronous: the response carries the job's
 * terminal state. COMPLETED covers a stored and a quarantined file; FAILED is an operational failure
 * that the job recorded. If the response is lost, the job still finished: Status tells the truth.
 */
@RestController
@RequestMapping(path = "/api/v1/datasets", produces = MediaType.APPLICATION_JSON_VALUE)
class ProcessingController {

    private final WorkflowService workflow;

    ProcessingController(WorkflowService workflow) {
        this.workflow = workflow;
    }

    @PostMapping("/{datasetId}/execute")
    ExecuteResponse execute(@PathVariable("datasetId") String datasetId) {
        ExecutionResult result = workflow.execute(UploadController.parseId(datasetId));
        return new ExecuteResponse(result.jobId(), result.datasetId(), result.state());
    }

    /**
     * A controlled manual retry (handbook chapters 11 and 15): a new job for a dataset whose earlier
     * jobs all FAILED and none is blocked for review. 409 PROCESSING_CONFLICT when not eligible.
     */
    @PostMapping("/{datasetId}/retry")
    ExecuteResponse retry(@PathVariable("datasetId") String datasetId) {
        ExecutionResult result = workflow.retry(UploadController.parseId(datasetId));
        return new ExecuteResponse(result.jobId(), result.datasetId(), result.state());
    }

    /** 200 response of Execute and retry. */
    record ExecuteResponse(UUID jobId, UUID datasetId, JobState state) {}
}
