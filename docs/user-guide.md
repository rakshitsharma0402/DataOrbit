# DataOrbit v2 user guide

DataOrbit v2 is a single-host data platform: it takes data files in, checks them, keeps every version with its schema, quality results and lineage, transforms them with code-defined pipelines, and hands results back out as verified downloads. This guide follows the web application page by page. Installation is in the [README](../README.md) and [`deploy/README.md`](../deploy/README.md); the HTTP API is described by [`docs/api/openapi-v2.json`](api/openapi-v2.json) (served at `/api/v2/openapi.json`).

Each section says what v2.0.0 does. Capabilities planned for v3 are listed at the end and marked as planned; nothing in the other sections is planned work. Known limitations: [`docs/known-limitations.md`](known-limitations.md).

## 1. Accounts, workspaces and roles

- **Sign in** with a username and password. Sessions end after 30 minutes without a request and 12 hours after sign-in at the latest (settings in `docs/setup.md`). Repeated failed sign-ins are refused for a while (`429` with the time to wait).
- The **first platform administrator** is created at the first start (`docs/setup.md`, "V2 sign-in and settings"). Platform administrators create accounts and workspaces under **Administration**, and read the platform audit log there.
- Data lives in **workspaces**. Every installation has a default workspace; the switcher in the header lists only the workspaces the account belongs to. Nothing in one workspace is visible from another.
- Each member has a **role** in a workspace, managed by its administrators under **Members**:

| Role | Can |
|---|---|
| Viewer | Read assets, versions, schemas, quality results, lineage, pipelines, runs and jobs; download |
| Member | Everything a viewer can, plus upload and ingest, edit assets and quality rules, write and run pipelines, export, cancel jobs |
| Administrator | Everything a member can, plus delete assets and versions, act on the review queue, manage members and the workspace, read the audit log |

The header also has the account menu (sign out), the light and dark theme switch, and the live-update indicator: pages refresh on their own when something changes, and the indicator shows when that connection is paused or reconnecting.

## 2. Overview

The start page of a workspace: totals (assets, available versions, storage used), ingestion and quality outcomes and job outcomes per kind over the last 7 days (or another period up to 90 days), the five latest ingestions and failed jobs, the application's health and the live activity.

## 3. Catalog

An **asset** is a named dataset with an owner, a description and tags; each upload or pipeline output adds a new **version**. Versions are immutable.

- **Catalog** lists assets with search, filters (tag, type, owner, state), sorting and paging.
- The **asset page** shows details, tags and owner (edited with a check that nobody changed the asset in between), the versions table, the quality rules (section 5) and upload of a new version.
- The **version page** shows the schema (fields, types, nullability) and what changed since the previous version, the format and CSV dialect, size, SHA-256, storage tier and the policy revision that chose it, the quality report and profile, lineage, exports and the download.
- **Deleting** an asset or a version keeps its bytes for 7 days (`dataorbit.catalog.deletion-retention`) before they are purged; the confirmation shows the purge date. A version cannot be deleted while a version created from it is still available (lineage guard).
- **Tiers**: HOT up to 10,000,000 bytes, WARM up to 100,000,000, COLD above (decimal bytes; settings `dataorbit.storage.classification.*`). The policy revision in force is recorded with each version.

## 4. Ingestion

**Ingestion → New ingestion** takes a file from the browser into an asset:

1. Choose the file and the target: a new asset name or an existing asset.
2. Check the **format** (CSV, JSON, JSON Lines or Parquet; taken from the file name) and, for CSV, the **dialect**: delimiter `,`, `;`, `|` or tab, and whether leading `#` lines are comments. The page suggests a dialect from the file's first bytes; the server validates the declared one.
3. Start. The upload shows the browser's real transfer progress. If the response is lost, the page reads the request's status instead of sending again.

The request page then shows the job's current step with measured progress (a percentage only where the server measures bytes of a known size), any content problems by line, and the result:

- **Registered**: the file is valid and is now a version of the asset, with its schema, quality report and profile.
- **Quarantined**: the content is invalid (the problems are listed). Its bytes are kept for 7 days (`dataorbit.ingestion.quarantine-retention`) and then removed. Invalid content is a result, not a failed job.

Upload state, job state and result are separate columns in the **Ingestion** list, because they are separate facts. One upload is at most 250,000,000 bytes (`dataorbit.ingestion.upload.max-bytes`).

## 5. Data quality

Each asset has **quality rules**, edited on the asset page and kept as revisions: `NOT_NULL`, `UNIQUE`, `RANGE`, `PATTERN`, `ALLOWED_VALUES` and `ROW_COUNT`, each with severity `ERROR` or `WARNING`. Every ingestion evaluates the asset's current rules and profiles the file (row count; per column the empty count, minimum and maximum). The version page shows the report: each rule's outcome, counts and up to 20 failing line numbers, never data values. Failing rules do not fail the ingestion.

## 6. Pipelines

A **pipeline** is a definition written as code, YAML by default or JSON, that reads asset versions, transforms them and writes new versions. Specification: [`docs/design/v2/06-pipeline-definition.md`](design/v2/06-pipeline-definition.md); examples: [`docs/design/v2/pipeline/examples/valid/`](design/v2/pipeline/examples/valid/).

```yaml
schemaVersion: 1
name: daily-sales-summary
parameters:
  min_amount: { type: number, default: 0 }
inputs:
  orders: { asset: orders }            # latest version, or a fixed "version: 3"
outputs:
  sales_summary: { asset: sales-summary, format: parquet }
schedules:
  - cron: "0 2 * * *"
    timeZone: Europe/London
nodes:
  - id: summarize
    type: sql
    inputs: [orders]
    query: |
      SELECT region, count(*) AS order_count, sum(amount) AS revenue
      FROM orders WHERE amount >= $min_amount GROUP BY region
  - id: save
    type: write
    inputs: [summarize]
    output: sales_summary
```

- **Node types**: `sql` (one `SELECT` on embedded DuckDB; parameters are bound values, never pasted into the text), `transform` (`select`, `rename`, `filter`, `cast`, `deduplicate`, `sort`, `union`), `quality` (the rules of section 5, blocking by default) and `write`. Nodes can have retries and timeouts.
- **New pipeline** checks the definition on the server and lists each problem by its JSON Pointer. A definition can be saved as a draft while it is invalid; only a valid version can be active.
- The **pipeline page** shows the definition of each version, the read-only graph (with the same graph as a text list), versions (publish a new one, activate an earlier one), schedules with their next and last firing, and the run history.
- **Runs** start from the pipeline page with parameter values, or from a schedule (`cron` in a time zone, or a single time). One run of a pipeline is active at a time. A run registers all its outputs at the end, or none: a failed or cancelled run leaves no partial versions.
- The **run page** shows each step's state, attempts, time, rows, outputs and quality results, the input versions, and cancel.

## 7. Lineage

Every ingestion and pipeline run records where each version came from. The **lineage** section of a version page and its full lineage page show the versions upstream and downstream (1 to 10 steps away) as a graph in which every version is a link, with the same graph as a text list. Deleted and purged versions stay on the graph, drawn dashed.

## 8. Delivery

- **Download** a version from its page. Every download checks the stored object's size and SHA-256 first; a changed object is refused (`409 STORED_OBJECT_CHANGED`) and nothing is served.
- **Export** a version to a downloadable file from the version page. The export runs as a job that copies and checks the bytes; **Delivery** lists every export with its state, size and checksum.

## 9. Operations

- **Review** (workspace administrators) lists what needs a person: jobs and uploads in `RECOVERY_REQUIRED` and blocked maintenance tasks. Each action (retry, close, discard) is behind a confirmation, checks the evidence again first and is recorded. DataOrbit never guesses: when the evidence is unclear, bytes are kept and the item waits here.
- **Audit log** (workspace administrators) lists sign-ins, membership changes, deletions, quality rule changes, pipeline changes and runs, exports, downloads, cancellations and review actions, filtered by actor, action, resource and date. Records cannot be changed or deleted.
- **Health and metrics**: `/actuator/health` (public, status only) and `/actuator/metrics` (platform administrators).
- **Backup and restore**: [`docs/operations/backup-and-restore.md`](operations/backup-and-restore.md) for direct runs, [`deploy/README.md`](../deploy/README.md) for the Compose package.
- **Upgrading from V1**: [`docs/operations/upgrading-from-v1.md`](operations/upgrading-from-v1.md).

## 10. Planned for v3 (not in v2.0.0)

v3 is the final planned major version ([v2 book, section 9.10](book/v2/DataOrbit-v2-Engineering-Book.md)). Planned, not implemented:

- A visual pipeline editor over the v2 pipeline model.
- Connectors (PostgreSQL, MySQL, REST API and S3-compatible sources, incremental loads), an S3 storage provider and resumable uploads.
- External processing (a Spark adapter) and streaming ingestion as micro-batches.
- OpenID Connect single sign-on, retention policies, sensitive-data masking and column-level lineage.
- Dashboards, trends, alerts and notifications.
- A stable versioned REST API, an SDK, a command-line client and a plugin framework (the only way user-written code will run).
- A hardened Docker Compose package with online backup.
