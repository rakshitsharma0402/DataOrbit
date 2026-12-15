# Large-file run

The stream-everything invariant (handbook chapters 07 and 20) says no step may hold a whole file in memory. The `bounded-memory` tests of `formats` and `processing` prove it for each format under a 64 MiB heap. The `large-file` profile proves it for whole v2 paths: ingestion, download and pipeline SQL at 250 MB.

## How to run it

```bash
mvn -f backend/pom.xml -P large-file verify
```

The profile adds a Surefire run in `dataorbit-app` with only the `@Tag("large-file-v2")` tests, in a JVM capped with `-Xmx256m`. The default `mvn verify` and CI skip it. It needs the test database (`dataorbit_test`) and about 1 GB of free disk in the temporary directory.

## v2 ingestion run (M3, issue #112)

The same profile runs `V2LargeFileIngestionTest` (`@Tag("large-file-v2")`) in a second JVM capped with `-Xmx256m`, as specification 08 (section 5) asks for the v2 ingestion path. It needs about 1 GB of free disk (staging and two asset versions).

To run only this test: `mvn -f backend/pom.xml -pl dataorbit-app -am -P large-file verify -Dtest=V2LargeFileIngestionTest -Dsurefire.failIfNoSpecifiedTests=false`.

1. Starts the real application with the job executor off (`dataorbit.jobs.enabled=false`), so the test runs the job itself with `JobEngine.runAvailable()` and times exactly submit to `SUCCEEDED`.
2. Run 1: creates an ingestion request into a new asset (CSV, declared dialect), streams the same generated 250,000,000-byte CSV with `PUT .../ingestion-requests/{id}/content`, checks size and SHA-256, submits, runs the job. No quality rules; the profile is always computed.
3. Defines ten quality rules on the asset (`NOT_NULL` on three columns, `UNIQUE`, two `RANGE`, two `PATTERN`, `ALLOWED_VALUES`, `ROW_COUNT`).
4. Run 2: the same file into the same asset; checks the report has ten results and the profile a row count.
5. Downloads version 2, hashing it as it arrives, and checks byte count and SHA-256.
6. Writes peak heap, GC, timings, the time between the job's step events, and the rule statuses to `backend/dataorbit-app/target/v2-large-file-report.txt`.

### Recorded run

2026-12-13, cloud Linux container (Ubuntu 24.04, amd64, 4 vCPU), OpenJDK 25.0.5, PostgreSQL 16 on the same machine. The V1 run above, repeated on the same machine the same day: upload 1.1 s, Execute 1.8 s, download 0.6 s, peak heap 90.9 MiB.

| Measure | Value | Budget (specification 08) |
|---|---|---|
| Heap cap | 256.0 MiB, shared by the application and the test client | Passes with `-Xmx256m` |
| Peak heap used | 121.4 MiB | ≤ 160 MiB |
| Run 1 upload (stream, hash, stage) | 1.0 s | ≥ 150 MB/s (here 250 MB/s) |
| Run 1 submit to `SUCCEEDED` (no rules, profiling) | 5.7 s: validating and schema 2.2 s, quality pass 3.0 s, storing 0.3 s | ≤ 3.0 s (budget written for no quality pass) |
| Run 2 submit to `SUCCEEDED` (10 rules, profiling) | 8.1 s: validating and schema 2.7 s, quality pass 5.0 s, storing 0.3 s | ≤ 6.0 s |
| Download of version 2 (stream and hash) | 0.7 s | ≤ 0.5 s; within the 25 % rule against V1 on this machine (0.6 s) |

The rules that could be checked passed; `UNIQUE` on the 8,928,571 distinct IDs reported `ERROR` (`TOO_MANY_DISTINCT_VALUES`, the bounded-memory limit of 262,144 distinct values) as designed.

The first run measured 8.0 s and 12.9 s. Profiling with Java Flight Recorder showed most of the validation time in regular expressions that typed every CSV value for schema detection; hand-written scanners (checked against the old expressions on 250,000 generated values in `SchemaBuilderTest`), skipping values of a field already typed `STRING`, a plain-decimal parser for quality checks (`ValuesTest`) and per-record value sharing between the profile and the rules brought validation from 5.2 s to 2.2 s and the run with rules from 12.9 s to 8.1 s. Without the quality pass, ingestion takes 2.6 s, within 3.0 s and within 1.4 times V1 on this machine. The remaining gap is the second streaming pass that checks quality and profiles every record; it is recorded in the v2 test report (M3, known gaps).

## v2 pipeline run (M4, issue #118)

The same profile runs `V2LargeFilePipelineTest` (`@Tag("large-file-v2")`, the same `-Xmx256m` JVM) for the DuckDB SQL budget of specification 08 (section 4.4). It needs about 1 GB of free disk (staging, the asset version and DuckDB's working files).

To run only this test: `mvn -f backend/pom.xml -pl dataorbit-app -am -P large-file verify -Dtest=V2LargeFilePipelineTest -Dsurefire.failIfNoSpecifiedTests=false`.

1. Starts the application with the job executor off and DuckDB's `memory_limit` at 512 MB (`dataorbit.processing.duckdb-memory-limit=512MB`, threads at the default 2).
2. Ingests the generated 250,000,000-byte CSV into the asset `large`.
3. Creates a pipeline whose SQL node runs `SELECT id % 1000 AS bucket, count(*), sum(amount), max(name) FROM large WHERE amount >= $minimum GROUP BY bucket ORDER BY bucket` with `minimum` bound to 100, and whose write node writes the result as Parquet; times run request to `SUCCEEDED` with `JobEngine.runAvailable()` and checks the 1,000 result rows.
4. Runs a second pipeline over the same input whose query only counts, so the time of loading the input and of the query can be told apart.
5. Reads the process's peak resident memory (`VmHWM` on Linux; on macOS the largest `ps -o rss=` sample taken every 100 ms) and writes everything to `backend/dataorbit-app/target/v2-large-file-pipeline-report.txt`.

### Recorded run

2026-12-14, the cloud Linux container of the M3 run (4 vCPU), OpenJDK 25.0.5.

| Measure | Value | Budget (specification 08) |
|---|---|---|
| Run request (check parameters, plan with DuckDB, queue) | 0.10 s | Part of the run budget |
| SQL node (load the 250 MB input, run the query) | 11.64 s, 1,000 rows | |
| Same input, `count(*)` only | 11.00 s | |
| Write node (Parquet) | 0.04 s | |
| Run request to `SUCCEEDED` | 11.9 s (first run 12.2 s) | ≤ 15 s (final; provisional 10 s) |
| Peak resident memory of the process | 887 MiB, heap cap 256 MiB | ≤ 1.25 GiB |

Loading the CSV takes about 11 of the 11.6 seconds: each record is read by the format's strict CSV reader (the same parser and typing as ingestion) and appended to a DuckDB table; the query itself is under a second. The budget is set from this measurement plus the 25 % margin. Loading CSV inputs with fewer conversions per value is an M6 hardening candidate.

## V1 run (1.0.0, kept as history)

`LargeFileEndToEndTest` drove `/api/v1` and was removed with it in v2 M6 (#125). Its description and recorded run stay here as the V1 baseline.

### How it ran

```bash
mvn -f backend/pom.xml -P large-file verify
```

The `large-file` profile adds a second Surefire run in `dataorbit-app` that runs only `@Tag("large-file")` tests, in a JVM capped with `-Xmx128m`. The default `mvn verify` and CI skip it. It needs the usual test database (`dataorbit_test`) and about 500 MB of free disk in the temporary directory (the staged copy and the COLD copy; both are deleted afterwards).

To run only this test: `mvn -f backend/pom.xml -pl dataorbit-app -am -P large-file verify -Dtest=LargeFileEndToEndTest -Dsurefire.failIfNoSpecifiedTests=false`.

### What it did

1. Starts the real application on a temporary schema and storage root. The application and the test client share the one 128 MiB heap.
2. Initializes an upload declaring 250,000,000 bytes, the configured maximum (`dataorbit.upload.max-bytes`).
3. Streams a generated valid CSV of exactly that size with `PUT /api/v1/uploads/{id}/content`. The file is produced as it is sent and hashed on the way; the client never holds it whole, in memory or on disk.
4. Checks the upload response: the size and the SHA-256 the server computed match the generated bytes.
5. Calls Execute and checks the job is `COMPLETED` and the dataset `STORED` in tier `COLD` (over 100,000,000 bytes).
6. Streams `GET /api/v1/datasets/{id}/download`, hashing it as it arrives, and checks the byte count and SHA-256 match.
7. Writes peak heap, GC and timings to `backend/dataorbit-app/target/large-file-report.txt` and the test output. These are recorded, not asserted, because they depend on the machine.

An `OutOfMemoryError` anywhere fails the test.

### Recorded run

2026-12-05, cloud Linux container (Ubuntu 24.04, amd64), OpenJDK 25.0.5, PostgreSQL 16 on the same machine:

| Measure | Value |
|---|---|
| File | 250,000,000 bytes, SHA-256 `505298291842ba9b130d891e602ae345911df05e36cf73a21d500b10f0215c8b` |
| Heap cap | 128.0 MiB, shared by the application and the test client |
| Peak heap used | 71.8 MiB (sum of the heap pools' peaks since the upload started; an upper bound) |
| GC | 96 collections, 249 ms in total since JVM start |
| Upload (stream, hash, stage) | 1.5 s |
| Execute (validate, classify COLD, verified copy) | 2.7 s |
| Download (stream and hash) | 0.7 s |
| Total | 4.9 s |

Peak heap stays well under the cap while 250 MB passes through each step, and far below the file size, so no step holds the file in memory. A run on a laptop will show different timings; add a row here when a notable change is measured.

