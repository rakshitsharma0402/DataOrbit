# Known limitations of DataOrbit v2

DataOrbit v2 is a single-host data platform: one application process, one PostgreSQL database and one storage root, run directly or as the Docker Compose package (`deploy/`). The limitations below are known and accepted for v2.0.0. None is a safety defect: in every case bytes are kept and the state shown is the true one. Each entry gives its impact and the workaround.

Recorded for v2 Milestone 6 (issue #128) on 2026-12-16, following [ADR-0015](adr/0015-resolving-v1-limitations-in-v2.md). Numbers L1 to L17 are the V1 limitations of `v1.0.0`; the table at the end says what happened to each. New v2 limitations start at L18. Add an entry when a new limitation is found; remove one when a later version lifts it.

## Scope and deployment

| # | Limitation | Impact | Workaround |
|---|---|---|---|
| L2 | One application per database. The running application holds the database's ownership lock (ADR-0002). | A second application on the same database refuses to start; the platform does not scale out across hosts. | Stop the first one, or give the second its own database and storage root. Scaling out is not planned (v3 keeps the single-host design). |
| L3 | Local filesystem storage only (provider `local`), one storage root. Tiers HOT, WARM and COLD are folders on the same disk. | No cloud or network object storage. | Put the storage root (or the Compose `storage` volume) on the disk that should hold the data, and back it up with the database (L9). An S3-compatible provider is planned for v3. |
| L4 | Verified on macOS (Apple silicon) and Linux. Windows is not tested. | Paths, the bash scripts in `scripts/` and file locking may behave differently on Windows when run directly. | Use the Docker Compose package, which runs wherever Docker runs, or macOS or Linux. |
| L18 | Accounts are local only: no single sign-on (OIDC, SAML, LDAP), no multi-factor sign-in and no self-service password reset. | Administrators create accounts and set initial passwords under **Administration**. | Use long passwords; sign-in attempts are rate limited per username and per client. OpenID Connect single sign-on is planned for v3. |
| L19 | No user-written code runs in v2: pipelines use SQL (one `SELECT` on DuckDB) and the native transformations only. | Logic that needs Python, Java or user-defined functions cannot be expressed in a pipeline. | Prepare such data outside DataOrbit and ingest the result. The plugin framework of v3 adds node types for user code. |
| L20 | Pipelines are edited as YAML or JSON text; the graph is read-only. | No drag-and-drop editing. | The server validates every definition and lists each problem by JSON Pointer; the examples in `docs/design/v2/pipeline/examples/` are a starting point. The visual editor is planned for v3. |
| L21 | Ingestion has one source, the browser file upload (`file-upload` connector), and exports have one destination, a downloadable file (`FILE`). | No database, API or object-store connectors, no push to other systems. | Download exports and move them with existing tools. PostgreSQL, MySQL, REST API and S3-compatible sources are planned for v3. |

## Size and content limits

| # | Limitation | Impact | Workaround |
|---|---|---|---|
| L5 | One upload is at most 250,000,000 bytes (`dataorbit.ingestion.upload.max-bytes`, decimal). A CSV record is at most 4,194,304 bytes, a field at most 1,000,000 UTF-16 code units, a header at most 1,000 columns (`dataorbit.formats.csv.*`); at most 100 issues are reported per file. JSON and JSON Lines have their own record, string, nesting and field limits. | Larger uploads are refused (`413`); files over the record, field or column limits are quarantined as invalid; reports of very broken files are truncated. | Split large files before upload. The limits are settings and can be raised after measuring memory (`-P large-file`, `docs/testing/large-file-run.md`). |
| L7 | A download's filename is a sanitized form of the original (separators, control and format characters removed, reserved characters replaced, at most 255 bytes). | The downloaded file's name can differ from the uploaded one. | Rename after download; the original name stays in the ingestion request. |
| L22 | CSV dialects are declared, not guessed: the delimiter (`,`, `;`, `\|`, tab) and leading `#` comment lines. The upload page suggests a dialect from the file's first bytes, but the server validates only the declared one. Text must be UTF-8. | A file declared with the wrong dialect is quarantined as invalid. Other encodings are refused. | Check the suggested dialect before submitting; convert other encodings to UTF-8 first. |
| L23 | Pipeline SQL over a 250 MB CSV input takes about 9 s (budget 15 s, `docs/testing/large-file-run.md`); most of it is loading the CSV into DuckDB. | Large pipelines are batch work, not interactive. | Store inputs that pipelines read often as Parquet, which DuckDB reads directly. |

## Operations and recovery

| # | Limitation | Impact | Workaround |
|---|---|---|---|
| L9 | Backup needs the application stopped (`scripts/backup.sh` and the Compose `tools` service take the ownership lock). Restore goes only into a new, empty database and storage root; switching to the restored copy is manual. | Short downtime for each backup; no point-in-time recovery between backups. | Schedule backups at quiet times; follow `docs/operations/backup-and-restore.md` or `deploy/README.md`. Online backup is planned for v3. |
| L12 | Staged copies are removed by maintenance on its interval (30 s by default), not at once; quarantined files are removed after `dataorbit.ingestion.quarantine-retention` (7 days); deleted versions keep their bytes for `dataorbit.catalog.deletion-retention` (7 days) before the purge. | Disk use is briefly up to twice the file size; an invalid file cannot be retrieved after its quarantine ends. | Keep free disk of at least twice the largest upload. |
| L24 | When the database becomes unreachable, the application stops (it can no longer prove it owns the database) and needs a restart; requests during the outage answer `503 SERVICE_UNAVAILABLE`. | A database outage interrupts work in progress. Interrupted jobs are reconciled from evidence at the next start, never guessed. | In the Compose package the API container restarts on its own (`restart: unless-stopped`) once the database is back. When run directly, use a process supervisor. Drill results: `docs/testing/v2-test-report.md`. |
| L25 | The V1 tables are kept read-only as `v1_archive_*` after an upgrade from V1, and V1 1.0.0 cannot run on a migrated database. | The archive takes some space; going back to V1 means restoring the backup taken before the upgrade. | Follow `docs/operations/upgrading-from-v1.md`. A later release drops the archive tables. |

## Build and dependencies

| # | Limitation | Impact | Workaround |
|---|---|---|---|
| L14 | Embedded Tomcat (11.0.30) and the PostgreSQL JDBC driver (42.7.15) are pinned in `backend/pom.xml`, ahead of what Spring Boot 4.2.0 manages (11.0.27 and 42.7.14). | The overrides must be removed when Spring Boot catches up, or they will hold the libraries back. | Remove `tomcat.version`, `postgresql.version` and their entries in `dependencyManagement` when upgrading to a Spring Boot release that manages these versions or later. |
| L16 | TypeScript stays on 6.0.x: typescript-eslint 8.76 supports TypeScript up to 6.0. | No TypeScript 7 features. | Upgrade when typescript-eslint supports 7; nothing in v2 needs it. |
| L17 | Two permission tests (an unreadable storage root and an unreadable object) are skipped when the tests run as `root`, because `root` ignores file permissions. | Those two checks run only as a normal user. | Run the tests as a normal user; CI does. |

## What happened to the V1 limitations

| V1 | Outcome in v2.0.0 |
|---|---|
| L1 No authentication | Closed: local accounts, sessions, CSRF protection, sign-in rate limiting and workspace roles; TLS through the Compose package's Caddy proxy. Remaining gap: L18. |
| L2, L3, L4, L7, L9, L12, L17 | Kept, restated above. |
| L5 Size and content limits | Kept as settings, restated above; measured against the budgets of specification 08. |
| L6 Strict comma-only CSV | Closed: `;`, `\|` and tab delimiters, leading `#` comment lines. Remaining gap: L22. |
| L8 No progress percentage | Closed: measured progress over the live-update connection. |
| L10, L11 No resolution actions | Closed: confirmed review actions for stuck uploads, jobs and maintenance tasks (review queue). |
| L13 Generic error for changed objects | Closed: `409 STORED_OBJECT_CHANGED`. |
| L14 Tomcat pin | Kept, restated above: Spring Boot 4.2.0 still manages an older Tomcat. |
| L15 Dependabot off | Closed: `.github/dependabot.yml` proposes monthly grouped updates for Maven, npm, GitHub Actions and the Docker base images, and the release review runs `npm audit` and checks the backend dependencies (`docs/testing/v2-test-report.md`). |
| L16 TypeScript 6.0.x | Kept, restated above. |
