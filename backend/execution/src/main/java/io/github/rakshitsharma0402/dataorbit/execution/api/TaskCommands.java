package io.github.rakshitsharma0402.dataorbit.execution.api;

import java.util.Optional;
import java.util.UUID;

/** Schedules and reads maintenance tasks (specification 02, section 2.8). */
public interface TaskCommands {

    /**
     * Schedules a task. Runs inside the caller's transaction, so the task exists only if the caller's
     * change commits.
     *
     * @return the new task's ID
     * @throws IllegalStateException if an open task of the same type already exists for the subject
     */
    UUID schedule(NewTask task);

    /** The newest task of a type for a subject, if any. */
    Optional<MaintenanceTask> latest(UUID subjectId, TaskType type);
}
