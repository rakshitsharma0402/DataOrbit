package io.github.rakshitsharma0402.dataorbit.status;

import java.util.Objects;
import java.util.UUID;

/**
 * The task is no longer RUNNING under this run, or its dataset no longer matches what the task was
 * authorized for. The command changed nothing.
 */
public final class MaintenanceConflictException extends RuntimeException {

    private final UUID taskId;

    public MaintenanceConflictException(UUID taskId) {
        super("maintenance task " + Objects.requireNonNull(taskId, "taskId")
                + " is not in the state or ownership this command requires");
        this.taskId = taskId;
    }

    public UUID taskId() {
        return taskId;
    }
}
