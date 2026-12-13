# V2 unified job state model and migration of V1 job states

- Status: Accepted for implementation (V2 M0)
- Issue: #87
- Book references: sections 4.8, 5.10, 5.11, 8.7
- Builds on: [03 Data model](03-data-model.md) (`execution_jobs`, `execution_job_attempts`, `execution_job_events`)

One state model serves every kind of job in v2: ingestion (M3), pipeline runs (M4) and exports (M5). The book's section 5.10 gives a conceptual model and requires the final one to define every transition, the terminal states, retry behavior and recovery. This document is that final model. **Any transition not listed in section 3 is forbidden**, and the implementation rejects it.

## 1. Three things that stay separate

V1 kept upload state, job state and dataset disposition as separate dimensions and never collapsed them. v2 keeps that rule and adds the job's current step as a fourth, descriptive field.

| Dimension | Where | Values | Answers |
|---|---|---|---|
| Upload state | `ingestion_requests.upload_state` | `INITIALIZED`, `UPLOADING`, `STAGED`, `RECOVERY_REQUIRED` | Are the incoming bytes safely staged? |
| Job state | `execution_jobs.state` | Section 2 | Did the platform carry out the work? |
| Job step | `execution_jobs.step` | Handler-defined, for example `VALIDATING`, `CLASSIFYING`, `STORING`, `QUARANTINING` for ingestion; the node ID for a pipeline run | What is the running job doing now? |
| Disposition | `ingestion_requests.disposition` | `NONE`, `REGISTERED`, `QUARANTINED`, `EXPIRED` | What became of the data? |

An invalid file is still not an operational failure: its ingestion job moves through `VALIDATING` and `QUARANTINING` and ends `SUCCEEDED`, while the request's disposition is `QUARANTINED`. A quality-rule failure is likewise a result recorded in a quality report, not a failed job, unless the pipeline definition makes that check blocking (document 06).

## 2. Job states

| State | Active | Terminal | Meaning |
|---|---|---|---|
| `QUEUED` | yes | no | Waiting for the executor. No attempt is running. |
| `RUNNING` | yes | no | Exactly one attempt, owned by one application run, is executing. |
| `RETRY_PENDING` | yes | no | An attempt ended with a retryable failure and clean evidence; another attempt is due at `next_attempt_at`. |
| `RECOVERY_REQUIRED` | yes | no | The outcome of an attempt cannot be proven from the evidence. Bytes are preserved and nothing continues until a confirmed review action. |
| `SUCCEEDED` | no | yes | The work finished and its results are committed. |
| `FAILED` | no | yes | The work stopped with an operational failure and clean evidence; no further attempt will run. |
| `CANCELLED` | no | yes | A user or the system cancelled the job before it finished; any partial outputs of the job were cleaned up or never registered. |

"Active" means the job holds the single active-job slot of its subject (partial unique index `execution_jobs_one_active_per_subject`). `RECOVERY_REQUIRED` is active on purpose: no second job may start on a subject whose last outcome is unknown.

**Differences from the book's conceptual model.** The book shows `CREATED` and a path `FAILED → RETRY_PENDING`.

- `CREATED` is not a stored state. A job row is inserted in the same transaction as the request that needs it and is immediately eligible to run, so `CREATED` would only ever be visible inside that transaction. Jobs are inserted as `QUEUED`; the event `JOB_CREATED` still records the creation.
- An attempt failure that will be retried is not a job failure. It goes `RUNNING → RETRY_PENDING` directly, and `FAILED` stays terminal. A user who wants to try a failed job again starts a new job for the same subject (section 5.3), which keeps the failed job's history intact, as V1's manual retry did.

```mermaid
stateDiagram-v2
    [*] --> QUEUED : create
    QUEUED --> RUNNING : claim attempt
    QUEUED --> CANCELLED : cancel
    RUNNING --> RUNNING : step or progress
    RUNNING --> SUCCEEDED : finalize
    RUNNING --> RETRY_PENDING : retryable failure, attempts left, clean evidence
    RUNNING --> FAILED : non-retryable or attempts exhausted, clean evidence
    RUNNING --> CANCELLED : cancel reached a safe point
    RUNNING --> RECOVERY_REQUIRED : outcome cannot be proven
    RETRY_PENDING --> QUEUED : retry due
    RETRY_PENDING --> CANCELLED : cancel
    RECOVERY_REQUIRED --> QUEUED : confirmed review, retry
    RECOVERY_REQUIRED --> FAILED : confirmed review, close
    SUCCEEDED --> [*]
    FAILED --> [*]
    CANCELLED --> [*]
```

*Figure 1. The v2 job state machine. Every arrow is a row of the transition table.*

## 3. Transition table

Every transition is one short transaction that updates the job conditionally (`WHERE job_id = ? AND state = ? [AND attempt = ? AND owner_run_id = ?]`), requires exactly one changed row, appends a job event to `execution_job_events` and writes the outbox entry, all atomically. A transition whose update changes zero rows is a conflict, never a silent success.

| # | From | To | Trigger | Guard | Job event (outbox event) |
|---|---|---|---|---|---|
| T1 | (none) | `QUEUED` | `JobCommands.create` inside the caller's transaction (ingestion submit, pipeline run, schedule fire, export request) | No active job for (`kind`, `subject_id`); caller holds the required permission | `JOB_CREATED` (`execution.job.created`) |
| T2 | `QUEUED` | `RUNNING` | Executor claims the oldest queued job | This run holds runtime ownership (ADR-0002); a concurrency slot is free; `cancel_requested = false`; `attempt_count < max_attempts`. Inserts attempt `attempt_count + 1` with `owner_run_id` and `deadline_at` | `JOB_STARTED` (`execution.job.started`) |
| T3 | `QUEUED` | `CANCELLED` | `JobCommands.cancel` | Caller may cancel the job | `JOB_CANCELLED` (`execution.job.cancelled`) |
| T4 | `RUNNING` | `RUNNING` | Handler reports a new step or a measured progress | Fenced on job, attempt, owner run | `JOB_STEP_CHANGED` for steps (`execution.job.progressed` for progress, WebSocket only, not stored) |
| T5 | `RUNNING` | `SUCCEEDED` | Handler finalizes | Fenced; the handler's own facts (version, lineage, cleanup task) commit in the same transaction; attempt → `SUCCEEDED` | `JOB_SUCCEEDED` (`execution.job.succeeded`) |
| T6 | `RUNNING` | `RETRY_PENDING` | Handler reports a retryable failure, or the attempt timed out | Fenced; `attempt_count < max_attempts`; the handler confirms clean evidence (section 6); attempt → `FAILED` or `TIMED_OUT`; sets `next_attempt_at` | `JOB_RETRY_SCHEDULED` (`execution.job.retry-scheduled`) |
| T7 | `RUNNING` | `FAILED` | Handler reports a non-retryable failure, or a retryable one with no attempts left | Fenced; clean evidence; attempt → `FAILED` or `TIMED_OUT`; sets `failure_code`, `safe_diagnostic` | `JOB_FAILED` (`execution.job.failed`) |
| T8 | `RUNNING` | `CANCELLED` | Handler reaches a safe point with `cancel_requested = true` | Fenced; the handler removed its own partial outputs or proved none were written; attempt → `CANCELLED` | `JOB_CANCELLED` (`execution.job.cancelled`) |
| T9 | `RUNNING` | `RECOVERY_REQUIRED` | Handler cannot prove the outcome, or startup reconciliation finds evidence it cannot classify (section 7) | Fenced (or, for reconciliation, the attempt's owner run is proven gone by the ownership lock); attempt → `INTERRUPTED` or `FAILED` | `JOB_RECOVERY_REQUIRED` (`execution.job.recovery-required`) |
| T10 | `RETRY_PENDING` | `QUEUED` | Executor finds `next_attempt_at <= now` | `cancel_requested = false` | `JOB_REQUEUED` |
| T11 | `RETRY_PENDING` | `CANCELLED` | `JobCommands.cancel` | Caller may cancel the job | `JOB_CANCELLED` (`execution.job.cancelled`) |
| T12 | `RECOVERY_REQUIRED` | `QUEUED` | Confirmed review action "retry" (M3) by a workspace administrator | The handler's `reconcile` now reports clean evidence; grants one additional attempt (`max_attempts + 1`) | `JOB_REVIEW_RETRIED` (`execution.job.review-retried`) |
| T13 | `RECOVERY_REQUIRED` | `FAILED` | Confirmed review action "close as failed" (M3) by a workspace administrator | Bytes stay preserved; any blocked cleanup stays `BLOCKED` until reviewed separately | `JOB_REVIEW_CLOSED` (`execution.job.failed`) |

Also stored, without a state change:

- `JOB_CANCEL_REQUESTED` when `cancel` sets `cancel_requested` on a `RUNNING` job.
- `JOB_RECONCILED` when startup reconciliation finishes a job it could prove (it then applies T5, T6, T7 or T9 and records that event as well).

**Terminal states never move.** `SUCCEEDED`, `FAILED` and `CANCELLED` accept no transition. A request to cancel a finished job returns `409 JOB_ALREADY_FINISHED`. If a cancel and a finalize race, whichever transaction commits first wins and the other sees zero changed rows.

## 4. Attempts

A job has one or more attempts (`execution_job_attempts`). Attempt states:

| Attempt state | Set by |
|---|---|
| `RUNNING` | T2 |
| `SUCCEEDED` | T5 |
| `FAILED` | T6, T7, T9 |
| `TIMED_OUT` | T6, T7 after the deadline passed |
| `CANCELLED` | T8 |
| `INTERRUPTED` | Startup reconciliation, for an attempt whose owner run is gone (T6, T7 or T9 follows) |

At most one attempt per job is `RUNNING` (partial unique index). The attempt carries the claim: `owner_run_id` is the application run that holds the runtime ownership lock, and every fenced update names `job_id`, `attempt` and `owner_run_id` together. A stale handler that wakes after its attempt was reconciled cannot change anything: its update changes zero rows.

## 5. Retries

### 5.1 What is retryable

The handler classifies each failure; the defaults are:

| Failure | Retryable | Reason |
|---|---|---|
| Transient storage I/O (`IOException` other than an integrity mismatch), database connection lost before finalize | yes | May succeed on a later try |
| Attempt deadline passed (timeout) | yes, once evidence is clean | The work may be slow, not wrong |
| Integrity mismatch (size or SHA-256 differs from what was recorded) | no | Something changed the bytes; needs review, never a blind retry |
| Invalid pipeline definition, SQL error in DuckDB, missing input version | no | The same input fails the same way |
| Permission denied for the acting principal | no | Needs a change of permissions |
| Invalid data content | not a failure | Quarantine or quality result, job succeeds |

### 5.2 Policy

- `max_attempts` per job kind, from configuration: `INGESTION` 3, `PIPELINE_RUN` 1 (a pipeline's own node retries happen inside its attempt, document 06), `EXPORT` 3.
- Backoff before attempt *n* (n ≥ 2): 30 s × 2^(n−2), capped at 15 min. No random jitter, so tests are deterministic; the single embedded executor has no thundering-herd problem.
- Retries never create duplicate results (book 8.7). Every output an attempt writes is attributed to its attempt in the object key (ADR-0003 generalized: `.../<job>/<attempt>/...`), and only the finalize transaction makes it visible by registering it. An attempt that failed before finalize therefore left only unregistered objects, which a cleanup task removes after verifying they are not referenced.

### 5.3 Starting again after `FAILED`

A failed job is terminal. Running the same work again creates a **new job** for the same subject (T1), allowed only when the subject has no active job and the previous job is `FAILED` with clean evidence. This is the V1 manual retry, kept: the old job and its attempts stay as history.

## 6. Timeouts, cancellation and what happens to bytes

**Clean evidence** means the handler has checked, through `storage-api` inspection and its own records, that the attempt left no registered output and that every source object is intact. Only clean evidence allows T6, T7, T8, T10 or T12. Anything else is T9.

- **Timeouts.** Each attempt has `deadline_at = started_at + timeout_seconds`. The executor's watchdog sets the attempt's cancellation token when the deadline passes. Handlers check the token between stream chunks and between the three transaction regions; they never stop in the middle of a finalize transaction. A handler that stops for a timeout reports `TIMED_OUT` and its evidence, and T6, T7 or T9 follows.
- **Cancellation.** `QUEUED` and `RETRY_PENDING` jobs are cancelled at once (T3, T11). A `RUNNING` job gets `cancel_requested = true` and its token is set; the handler stops at the next safe point, removes the partial outputs of its own attempt, and finalizes `CANCELLED` (T8). If it cannot prove the partial outputs are gone, it reports T9 instead.
- **Source bytes are never removed by a failure, timeout or cancellation.** Staged uploads, input versions and quarantined files stay where they are. Only their normal lifecycle (staging cleanup after a registered version, quarantine expiry, version purge) removes them, through maintenance tasks with expected checksums.
- **Claims are released by the transition itself.** Leaving `RUNNING` ends the attempt; there is no separate lock to release and no lease that expires.

## 7. Recovery after a restart

No safety is ever inferred from elapsed time or file age (V1 rule, kept).

1. At startup the application acquires the runtime ownership lock (ADR-0002) before the executor starts. Holding the lock proves that no other run of DataOrbit is using this database, so every `RUNNING` attempt owned by another run ID was interrupted. That proof comes from the lock, not from how long ago the attempt started.
2. For each such attempt, the executor marks it `INTERRUPTED` and calls the handler's `reconcile(job, attempt)`. The handler inspects the evidence (storage inspection of attempt-attributed objects, its own records) and answers one of:
   - **Proven complete**: the outputs exist with the expected checksums and only the final commit is missing. The handler finishes the metadata commit (T5) and records `JOB_RECONCILED`.
   - **Proven clean**: no registered outputs, sources intact. T6 if attempts are left, otherwise T7.
   - **Uncertain**: anything else. T9, bytes preserved.
3. `QUEUED` and `RETRY_PENDING` jobs need no reconciliation; they simply run.
4. `RECOVERY_REQUIRED` jobs stay as they are until a confirmed review action (T12, T13), which arrives in M3 and closes V1 limitations L10 and L11.

Maintenance tasks keep their V1 states (`PENDING`, `RUNNING`, `RETRY_PENDING`, `BLOCKED`, `COMPLETED`) and the same recovery rule: a `RUNNING` task of a previous run is re-examined from evidence, and uncertain evidence makes it `BLOCKED`.

Confirmed review actions (M3, `job.review`, each recorded as an event) resolve what waits for a person:

| Item | Action | Effect |
|---|---|---|
| Job in `RECOVERY_REQUIRED` | `POST /jobs/{jobId}/review` `RETRY` | T12 when `reconcile` now reports clean evidence, otherwise refused with `JOB_NOT_REVIEWABLE` |
| Job in `RECOVERY_REQUIRED` | `CLOSE` | T13; bytes stay where they are |
| Upload in `RECOVERY_REQUIRED` | `POST /ingestion-requests/{requestId}/review` `DISCARD_UPLOAD` | Re-inspects the attempt's staging object: missing, or finalized and read in full, is removed with exactly the measured size and SHA-256 and the request returns to `INITIALIZED`; anything else is refused with `UPLOAD_RECOVERY_REQUIRED` (`ingestion.upload.review-discarded`) |
| Maintenance task in `BLOCKED` | `POST /maintenance-tasks/{taskId}/review` `RETRY` | Runs the handler again now; it completes only when its evidence is now clear, otherwise it stays `BLOCKED` and the action is refused with `TASK_NOT_REVIEWABLE` (`execution.maintenance-task.review-retried`) |
| Maintenance task in `BLOCKED` | `CLOSE` | New state `CLOSED` (migration V15); the bytes stay (`execution.maintenance-task.review-closed`) |

## 8. Migration of V1 job states

V1 has seven job states and a `retry_blocked` flag on failed jobs (`V3__retry_blocked_jobs.sql`). The migration (document 07) requires the V1 backend to have been started and stopped once, so its own startup reconciliation has already run. Each V1 job becomes one v2 job of kind `INGESTION` with one attempt.

| V1 state | V1 meaning | v2 job state | v2 attempt state | v2 step |
|---|---|---|---|---|
| `PENDING` | Claimed, no step started | `RECOVERY_REQUIRED` | `INTERRUPTED` | none |
| `VALIDATING` | Reading the staged file | `RECOVERY_REQUIRED` | `INTERRUPTED` | `VALIDATING` |
| `CLASSIFYING` | Choosing the tier | `RECOVERY_REQUIRED` | `INTERRUPTED` | `CLASSIFYING` |
| `STORING` | Copying to the tier | `RECOVERY_REQUIRED` | `INTERRUPTED` | `STORING` |
| `QUARANTINING` | Copying to quarantine | `RECOVERY_REQUIRED` | `INTERRUPTED` | `QUARANTINING` |
| `COMPLETED` | Stored or quarantined | `SUCCEEDED` | `SUCCEEDED` | last step from its events |
| `FAILED`, `retry_blocked = false` | Operational failure, evidence clean | `FAILED` | `FAILED` | last step from its events |
| `FAILED`, `retry_blocked = true` | Failed by reconciliation, evidence could not be verified | `RECOVERY_REQUIRED` | `FAILED` | last step from its events |

Why the active V1 states become `RECOVERY_REQUIRED`: after V1 has reconciled at its last startup, an active V1 job can only exist if the V1 backend stopped during processing after that startup. Its outcome is unknown, and the migration does not run handler logic, so it preserves the bytes and asks for review instead of guessing. In a cleanly stopped V1 installation there are no such jobs. V1 `retry_blocked` jobs map to `RECOVERY_REQUIRED` because that is exactly what the flag meant: evidence that needs a human decision; the review actions of M3 then resolve them.

Other V1 states map one to one:

| V1 dimension | V1 value | v2 value |
|---|---|---|
| Upload state | `INITIALIZED`, `UPLOADING`, `STAGED`, `RECOVERY_REQUIRED` | Same names in `ingestion_requests.upload_state`. A V1 `UPLOADING` row (backend stopped mid-upload) becomes `RECOVERY_REQUIRED`, for the same reason as above |
| Disposition | `NONE`, `STORED`, `QUARANTINED`, `EXPIRED` | `NONE`, `REGISTERED` (plus catalog version), `QUARANTINED`, `EXPIRED` |
| Maintenance task | `PENDING`, `RUNNING`, `RETRY_PENDING`, `BLOCKED`, `COMPLETED` | Same; `RUNNING` becomes `BLOCKED` (owner run gone, outcome unknown) |

## 9. Verification (M3 onward)

- A unit test enumerates every (from, to) pair of job states and asserts that exactly the transitions T1 to T13 are allowed, as V1's `JobState.canMoveTo` test did.
- Repository tests prove every fenced update changes zero rows when the job, attempt, owner run or state does not match.
- Failure-injection tests (book 8.8) cover restart during each ingestion step, timeout, cancellation during streaming, and a cancel racing a finalize.
- The migration rehearsal (M6) checks the table in section 8 on a copy of real V1 data.
