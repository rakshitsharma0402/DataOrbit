-- V2 M3 (#110): confirmed review actions for blocked maintenance tasks. "Close" ends a BLOCKED task
-- without touching its bytes, as the new state CLOSED; a closed task no longer counts as open.

ALTER TABLE execution_maintenance_tasks DROP CONSTRAINT execution_tasks_state_known;
ALTER TABLE execution_maintenance_tasks ADD CONSTRAINT execution_tasks_state_known
    CHECK (state IN ('PENDING', 'RUNNING', 'RETRY_PENDING', 'BLOCKED', 'COMPLETED', 'CLOSED'));

DROP INDEX execution_tasks_one_open;
CREATE UNIQUE INDEX execution_tasks_one_open
    ON execution_maintenance_tasks (subject_id, task_type) WHERE state NOT IN ('COMPLETED', 'CLOSED');
CREATE INDEX execution_tasks_by_workspace_state ON execution_maintenance_tasks (workspace_id, state, updated_at DESC);
