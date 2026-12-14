# V2 pipeline definition schema for YAML and JSON

- Status: Accepted for implementation (V2 M0)
- Issue: #89
- Book references: sections 3.6, 4.7, 5.7, 5.8, 5.11; Appendix A entries 68, 69 and 72
- Schema: [`pipeline/pipeline-definition.schema.json`](pipeline/pipeline-definition.schema.json) (JSON Schema 2020-12)
- Examples: [`pipeline/examples/`](pipeline/examples/)

A pipeline in v2 is written as code: YAML by default, JSON accepted. Both forms are validated by **one JSON Schema**, so there is exactly one pipeline model, which the read-only graph view in v2 and the visual editor in v3 both use (book 3.6). M4 builds parsing, validation, planning and execution on this document.

## 1. From text to a validated definition

1. **Size limit.** A definition is at most 256 KiB of text and 200 nodes.
2. **Parse.**
   - JSON is parsed as RFC 8259 JSON. Duplicate keys are rejected.
   - YAML is parsed with the **YAML 1.2 core schema** (so `yes`, `no`, `on` and `off` are strings, not booleans; YAML 1.1 parsers get this wrong). Duplicate keys, anchors and aliases, merge keys and custom tags are rejected: they are not needed to write a pipeline, and aliases are the usual way to make a small YAML file expand into a huge value.
   - Both produce the same JSON value. YAML 1.2 is a superset of JSON, so a JSON definition is also valid YAML and gives the same value either way.
3. **Schema validation** against `pipeline-definition.schema.json`. Unknown properties are errors everywhere (`additionalProperties: false`), so a typo never silently disables a setting.
4. **Semantic validation** (section 4): the rules a JSON Schema cannot express.
5. **Store.** The original text (for display, with its format) and a canonical JSON form (keys sorted, defaults applied) are stored in `pipelines_definition_versions` with the schema version and the SHA-256 of the canonical form. Execution always uses the canonical form, never re-parses the text.

Errors from steps 2 to 4 are returned together as `422 PIPELINE_DEFINITION_INVALID`; each `fieldErrors` item carries the JSON Pointer of the problem (for example `/nodes/2/inputs`), a stable code and a message, so the editor can point at the line.

## 2. Structure

```yaml
schemaVersion: 1              # required; v2 knows only 1
name: daily-sales-summary     # required; lower-case, digits and hyphens
description: ...
parameters:                   # typed run parameters, bound as values (never pasted into SQL)
  min_amount: { type: number, default: 0 }
inputs:                       # required; catalog assets read, by alias
  orders: { asset: orders, version: latest }   # or a pinned version number
outputs:                      # required; catalog assets written, by alias
  sales_summary: { asset: sales-summary, format: parquet, createIfMissing: true }
defaults:                     # node retries and timeout unless a node sets its own
  retries: { maxAttempts: 2, backoff: PT1M }
  timeout: PT15M
schedules:                    # optional; created for the active version
  - cron: "0 2 * * *"
    timeZone: Europe/London
nodes:                        # required; 1 to 200 nodes
  - id: summarize
    type: sql
    inputs: [orders]
    query: SELECT region, sum(amount) AS revenue FROM orders WHERE amount >= $min_amount GROUP BY region
  - id: save
    type: write
    inputs: [summarize]
    output: sales_summary
```

### 2.1 Node types

| Type | Purpose | Inputs | Specific fields |
|---|---|---|---|
| `sql` | One `SELECT` (or `WITH ... SELECT`) statement on embedded DuckDB | 1 or more; each is a table named by its alias or node ID | `query` |
| `transform` | A native transformation | 1 (2 or more for `union`) | `operation`: one of `select`, `rename`, `filter`, `cast`, `deduplicate`, `sort`, `union` |
| `quality` | Evaluate quality rules and record a quality report | exactly 1 | `rules` (`notNull`, `unique`, `range`, `pattern`, `allowedValues`, `rowCount`), `blocking` (default `true`) |
| `write` | Write its input as a new version of a declared output asset | exactly 1 | `output` (an output alias) |

Every node has an `id` (unique, usable as a table name), a `type`, optional `description`, `dependsOn` (ordering without data flow, for example "write only after the check passed"), `retries` and `timeout`.

There is **no node type that runs user-written code** (Python, shell, Java, JavaScript, user-defined SQL functions): v2 does not run user code (book 2.7, Appendix A entry 72). In v3, user code runs only through the plugin framework, which will add node types through a new schema version.

The book also lists ingestion, export and external-engine nodes (section 5.7). In v2, ingestion and export are their own operations with their own jobs (documents 02 and 04), not pipeline nodes, and external engines arrive in v3. Adding those node types later is an additive change under the compatibility rule of section 5.

### 2.2 Parameters, retries, timeouts and schedules

- **Parameters** have a type (`string`, `integer`, `number`, `boolean`, `date`, `timestamp`), an optional default and `required`. SQL refers to them as `$name` placeholders, which DuckDB binds as prepared-statement values; text substitution into SQL never happens. A run supplies values through the API or the schedule; missing required values fail the run request with `400`.
- **Retries** (`maxAttempts` 1 to 5, `backoff` as an ISO-8601 duration) apply to one node inside a run's attempt. The job-level attempts of document 04 are separate: a `PIPELINE_RUN` job has `max_attempts = 1` by default, so failures are retried where they happen, at the node.
- **Timeouts** are ISO-8601 durations (`PT30M`). A node that exceeds its timeout is stopped at its next safe point (document 04, section 6).
- **Schedules** are either `cron` (five fields, evaluated in `timeZone`, default UTC) or a single `at` instant, each with optional parameter values. Publishing a new active version replaces the pipeline's schedules in `execution_schedules` in the same transaction.

## 3. Examples

All examples are in [`pipeline/examples/`](pipeline/examples/).

| File | Form | Shows | Expected |
|---|---|---|---|
| `valid/01-daily-sales-summary.yaml` | YAML | SQL with a parameter, blocking quality check, nightly cron schedule, defaults | valid |
| `valid/01-daily-sales-summary.json` | JSON | The same pipeline as JSON, to show one schema validates both forms | valid |
| `valid/02-clean-customers.yaml` | YAML | Native transformations only (filter, rename, cast, deduplicate), pinned input version, node retries | valid |
| `valid/03-merge-regional-orders.json` | JSON | Union of two inputs, sort, non-blocking quality checks, one-time schedule, JSON Lines output | valid |
| `invalid/01-python-node.yaml` | YAML | A `python` node with code | schema error: unknown node type |
| `invalid/02-missing-fields.json` | JSON | Missing `inputs` and `outputs`, bad name, write node without `output` | schema errors |
| `invalid/03-unknown-schema-version.yaml` | YAML | `schemaVersion: 2` | schema error |
| `invalid/04-cycle.yaml` | YAML | Two nodes that depend on each other | semantic error: cycle |
| `invalid/05-unknown-reference-and-file-read.yaml` | YAML | Unknown node input, undeclared output, SQL reading a file | semantic errors |

### 3.1 Verification run

The examples were checked on 2026-12-12 with two independent JSON Schema 2020-12 implementations, Python `jsonschema` 4.26.0 and `ajv` 8 (Node.js), plus a prototype of the semantic rules in section 4. Both validators agreed on every file:

```text
VALID    valid/01-daily-sales-summary.json
VALID    valid/01-daily-sales-summary.yaml
VALID    valid/02-clean-customers.yaml
VALID    valid/03-merge-regional-orders.json
INVALID  invalid/01-python-node.yaml  (schema)
         /nodes/0/type: 'python' is not one of ['sql', 'transform', 'quality', 'write']
INVALID  invalid/02-missing-fields.json  (schema)
         /: 'inputs' is a required property
         /: 'outputs' is a required property
         /name: 'Bad Name' does not match '^[a-z][a-z0-9-]{0,62}$'
INVALID  invalid/03-unknown-schema-version.yaml  (schema)
         /schemaVersion: 1 was expected
INVALID  invalid/04-cycle.yaml  (semantic)
         /nodes: the dependency graph has a cycle among a, b, save
INVALID  invalid/05-unknown-reference-and-file-read.yaml  (semantic)
         /nodes/0/inputs: 'customers' is neither an input nor a node
         /nodes/0/query: 'read_csv' is not allowed (no file, network or catalog access)
         /nodes/1/output: 'other' is not a declared output
         /outputs/result: must be written by exactly one write node (found 0)
```

`invalid/04` and `invalid/05` pass the schema on purpose: they show the rules only semantic validation can catch. M4 turns these files into the fixtures of the pipeline validator's tests, so the examples and the implementation cannot drift apart.

## 4. Semantic rules (not expressible in the schema)

| Code | Rule |
|---|---|
| `DUPLICATE_NODE_ID` | Node IDs are unique, and no node ID equals an input alias. |
| `UNKNOWN_REFERENCE` | Every entry of a node's `inputs` is an input alias or a node ID; every `dependsOn` entry is a node ID. |
| `GRAPH_CYCLE` | The graph formed by `inputs` and `dependsOn` between nodes is acyclic. The plan is a topological order of it. |
| `UNKNOWN_OUTPUT` | A `write` node's `output` is a declared output alias. |
| `OUTPUT_NOT_WRITTEN_ONCE` | Every declared output is written by exactly one `write` node, so one run creates at most one version per output asset. |
| `INPUT_COUNT` | `transform` takes exactly one input, except `union`, which takes two or more. |
| `SQL_NOT_SINGLE_SELECT` | `query` is exactly one `SELECT` or `WITH ... SELECT` statement, checked by DuckDB's own parser (statement type), not by text matching. |
| `SQL_EXTERNAL_ACCESS` | The statement reads only its input tables: no table functions that read files or URLs (`read_csv`, `read_parquet`, `read_json`, `glob`, ...), no `COPY`, `ATTACH`, `INSTALL`, `LOAD`, `PRAGMA`, `SET`, `CALL` or DDL/DML. Checked on the parsed statement; at run time DuckDB also runs with external access disabled and its configuration locked, so a statement that slipped past validation still cannot reach the filesystem or network. |
| `UNDECLARED_PARAMETER` | Every `$name` in a query is a declared parameter. |
| `UNKNOWN_ASSET` (at run time) | Input assets exist in the workspace and have the requested version; output assets exist or have `createIfMissing: true`. Checked when a run is planned, because assets can change after a definition is published. |
| `COLUMN_UNKNOWN` (at plan time) | Columns named by native operations and quality rules exist in the input schema known from the catalog. Checked when a run is planned, with warnings at publish time where the schema is already known. |

## 5. Versions and compatibility

- **Pipeline versions.** Every publish creates a new immutable pipeline version (`version_number` 1, 2, 3, ...) with its text, canonical form and validation result. A pipeline has one active version; runs and schedules use the active version unless a run names another. Invalid versions can be stored as drafts but never run.
- **Schema version.** `schemaVersion` names the version of *this schema*. v2 defines only `1`.
- **Compatibility rule.**
  - Within schema version 1, changes are **additive only**: new optional properties, new node types, new operations, new rule kinds. Every definition valid under an earlier revision of schema version 1 stays valid and means the same thing. (Because unknown properties are errors, an older DataOrbit rejects a definition that uses a newer addition; it never misreads it.)
  - Removing or renaming a property, changing a default, or changing the meaning of an existing property requires **schema version 2**. The platform then keeps validating and running stored version-1 definitions unchanged, and converts a definition only when a user publishes a new pipeline version.
  - Any change to this schema is made in the same pull request as the validator change and its fixtures, and is recorded in this document.
- The v3 contract freeze (book 9.10) decides which schema version becomes permanent, and the visual editor of v3 writes the same definitions.

## 6. Implementation notes (M4)

Recorded with #113 so the code and this document agree.

- **Libraries (ADR-0008).** YAML is read by snakeyaml-engine 3.2 with its `CoreSchema` (YAML 1.2). Before any value is built, the parser's event stream is checked and anchors, aliases, tags (also standard ones such as `!!str`), merge keys (`<<` as a plain mapping key) and a second document are refused, so an alias bomb never expands. JSON is read by Jackson with duplicate keys and trailing content refused. The schema is checked by networknt json-schema-validator 3.0.9 (JSON Schema 2020-12, format assertions on). The validator bundles a copy of `pipeline-definition.schema.json`, and `DefinitionSchemaTest` keeps the copy equal to this document's schema.
- **Error codes.** Parse problems: `DEFINITION_TOO_LARGE`, `DEFINITION_EMPTY`, `DEFINITION_NOT_AN_OBJECT`, `JSON_SYNTAX`, `YAML_SYNTAX`, `DUPLICATE_KEY`, `YAML_ANCHOR`, `YAML_ALIAS`, `YAML_TAG`, `YAML_MERGE_KEY`, `YAML_MULTIPLE_DOCUMENTS`, `NON_STRING_KEY`, `NUMBER_NOT_FINITE` (pointer `""` for the whole text, with the line in the message). Schema problems: `SCHEMA_<KEYWORD>`, for example `SCHEMA_REQUIRED`, `SCHEMA_ENUM`, `SCHEMA_PATTERN`; where a `oneOf` fails, only the errors of the alternative the author meant are listed (the node `type` decides, then the presence of the discriminating property), and a `oneOf` that matches no alternative at all is reported once as `SCHEMA_ONE_OF`. Semantic problems use the codes of section 4, plus `PARAMETER_DEFAULT_INVALID` (a default that does not have its parameter's type), `QUALITY_RULE_INVALID` (the checks an asset's rule set gets, with the rule's pointer) and `NAME_MISMATCH` (a new version must keep the pipeline's name; a new name is a new pipeline).
- **SQL checks.** `SqlInspector` (in `processing`) passes the query to DuckDB's `json_serialize_sql` and walks the parsed statement. DuckDB serializes only `SELECT` statements, so any other statement is `SQL_NOT_SINGLE_SELECT`. Every table function is refused, not only those that read files, and so is a table named with a schema or catalog (`information_schema.tables`); a plain table name must be one of the node's inputs or one of the statement's own common table expressions.
- **Quality rules in a definition** map to the rule types of the quality module (`notNull` to `NOT_NULL`, and so on) with severity `ERROR`. A rule with `columns` becomes one rule per column, except `unique`, which checks a single column; a combined key can be built by a `sql` node and checked there.
- **Drafts.** A new pipeline needs a valid definition. Later versions may be stored as drafts (`draft: true`); an invalid definition is stored only as a draft, with its errors, and never becomes active. `POST .../pipelines/{pipelineId}/versions/{n}/activate` makes an earlier valid version active again.

Recorded with #114 (runs):

- **Starting a run.** `POST .../pipelines/{pipelineId}/runs` with optional `versionNumber` (default: the active version, which must be valid) and `parameters` answers `202` with the run and a `Location`. Parameters are checked against the definition (`PIPELINE_PARAMETERS_INVALID`), then the run is planned before anything is queued: every input asset must exist and have a schema, `latest` is resolved to a version number at this moment, and every node is dry-run on empty tables with the input columns (a `sql` node's query with the run's parameter values bound), so an unknown column is `PIPELINE_PLAN_INVALID` with the node's pointer (`/operation`, `/query` or the quality rule). A run is a `PIPELINE_RUN` job whose subject is the pipeline, so one pipeline has at most one active run (`409 JOB_CONFLICT`); the run ID is the job ID. Runs are listed at `GET .../pipelines/{pipelineId}/runs` (filters `state`, `createdFrom`, `createdTo`) and read at `GET .../runs/{runId}`, with one step per node (`pipelines_run_steps`).
- **Execution.** Nodes run in topological order (ties by node ID) in one sandboxed DuckDB session per attempt. Inputs are read from their exact versions and checked against the registered size and SHA-256 as they are read (`INPUT_CHANGED`, uncertain). Native operations run as SQL built from the operation, with values bound, never pasted into the text. A blocking quality node whose outcome is not passed fails the run with `QUALITY_CHECK_FAILED`; a non-blocking one records its results and the run goes on. Node retries and timeouts apply inside the attempt: a watchdog interrupts the session at the node's deadline (`NODE_TIMED_OUT`) or on cancel, and a retryable failure is retried after a back-off up to the node's `maxAttempts`. A `PIPELINE_RUN` job itself has one attempt.
- **All or nothing.** Each `write` node streams its output to an object keyed by the attempt (`pipeline-output` and `pipeline-asset` name-based UUIDs of the attempt key and output alias) and records size and SHA-256 on its step. Unlike the per-step finalize of specification 02, every output is registered in the job's finalize transaction: assets (when new), schemas, versions with `sourceJobId`, schema changes, `DERIVED_FROM` lineage edges (one per distinct source version) and `pipelines.run.succeeded`. A failed or stopped run registers nothing and its written objects are removed after their size and SHA-256 match.
- **Restart.** An attempt left by a stopped application is reconciled from evidence: an output already registered is uncertain (`JOB_OUTPUT_REGISTERED`); an object at an output key is removed only when it matches the size and SHA-256 recorded on its step, and otherwise kept as uncertain (`JOB_OUTPUT_UNPROVEN`, `RECOVERY_REQUIRED`). With clean evidence the run fails with `JOB_INTERRUPTED`, running steps become `INTERRUPTED` and pending ones `SKIPPED`.
- **Failure codes** on a run or step: `INPUT_CHANGED`, `INPUT_UNREADABLE`, `NODE_TIMED_OUT`, `NODE_IO_FAILED`, `PIPELINE_NODE_FAILED` (with the transformation code such as `COLUMN_UNKNOWN` or `TYPE_MISMATCH` in the diagnostic), `QUALITY_CHECK_FAILED`, `OUTPUT_INVALID`, `ENGINE_UNAVAILABLE`; for a `sql` node also `SQL_REFUSED` and `SQL_ERROR`. Events: `pipelines.run.requested`, `pipelines.step.completed`, `pipelines.step.failed`, `pipelines.run.succeeded`, beside the job's own `execution.*` events.

Recorded with #115 (SQL nodes):

- **Run time.** A `sql` node's query runs in the run's DuckDB session as `CREATE TABLE <node> AS <query>`. Before it runs, the text is parsed again by DuckDB in that session and the parsed statement is checked as at validation: exactly one `SELECT`, only the node's inputs and the statement's own common table expressions, no table functions, no names with a schema or catalog, no `current_setting` (it would show the engine's local paths), and only declared parameters (`SQL_REFUSED`). Then each `$name` placeholder is replaced by a positional one in the parsed statement, DuckDB regenerates the SQL from that checked parse (`json_deserialize_sql`), and that text runs with the values bound. Parameter values never become SQL text, and what runs is exactly what was checked.
- **Parameter values** are bound with their declared types: `string` as text, `integer` as `BIGINT`, `number` as `DOUBLE`, `boolean`, `date`, and `timestamp` as a UTC `TIMESTAMP`. A declared parameter without a value is bound as `NULL`.
- **Sandbox.** Even a statement that passed both checks runs with external access disabled, the configuration locked, the memory limit `dataorbit.processing.duckdb-memory-limit` and spill files in the session's own scratch directory under `dataorbit.processing.work-directory`, removed with the session. A file or URL read fails there with `SQL_REFUSED`. DuckDB's error text is never shown: a missing column is `COLUMN_UNKNOWN`, anything else `SQL_ERROR`.

Recorded with #116 (schedules):

- **Validation.** A cron schedule needs five fields that parse and a known time zone (`SCHEDULE_INVALID` at `/schedules/<i>/cron` or `/timeZone`). Each schedule's `parameters` must be a valid set of run parameters, checked like a run request (`PARAMETER_REQUIRED`, `PARAMETER_UNKNOWN`, `PARAMETER_TYPE` at `/schedules/<i>/parameters/<name>`).
- **Following the active version.** When a version becomes active (by publishing or `activate`), its schedules replace the pipeline's schedules in `execution_schedules` in the same transaction. The old rows become `REPLACED` and stay, because runs refer to them. A draft changes nothing. A one-time schedule whose instant has already passed when its version becomes active is stored `FINISHED` and never fires. `GET .../pipelines/{pipelineId}/schedules` lists the current schedules with their next and last fire.
- **Time zones.** Cron slots follow the wall clock of `timeZone`: `0 2 * * *` in `Europe/London` is 02:00 local time in winter and in summer. A local time that does not exist on a day (clocks going forward) has no slot that day. A local time that occurs twice (clocks going back) fires once, at its first occurrence.
- **Firing.** A background pass every `dataorbit.schedules.interval` (default 15 seconds, only when jobs run) fires each active schedule whose `next_fire_at` has come. The run is started as the system with the schedule's parameter values and `trigger: SCHEDULE`. Its job is created in the same transaction that moves the schedule to its first slot after the time of the fire, fenced on the slot, so slots missed while the application was stopped give one run, not one per slot. When no run can start (the previous run is still active, or the plan fails), the schedule still moves on and records `NOT_STARTED` with the error code, for example `JOB_CONFLICT`.
