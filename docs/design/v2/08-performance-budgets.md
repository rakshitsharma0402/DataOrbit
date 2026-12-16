# V2 performance budgets from measured V1 workloads

- Status: Accepted for implementation (V2 M0)
- Issue: #91
- Book references: sections 8.9, 8.10, 8.14
- Raw results: [`performance/v1-baseline-2026-12-12.json`](performance/v1-baseline-2026-12-12.json)
- Tools: [`performance/generate_csv.py`](performance/generate_csv.py), [`performance/v1_bench.py`](performance/v1_bench.py), and the V1 `large-file` profile ([large-file run](../../testing/large-file-run.md))

The book requires performance budgets "based on measured workloads rather than arbitrary numbers" (section 8.9). This document records what V1 1.0.0 actually does on a known machine, then sets each v2 budget from a named measurement. Budgets that V1 cannot measure (catalog search, pipelines, live updates) are marked provisional, with the milestone and method that will fix them.

## 1. Method

### 1.1 Machine and versions

| Item | Value |
|---|---|
| Machine | Cloud Linux container, 4 vCPU Intel Xeon @ 2.30 GHz, 15 GiB RAM, virtio disk with ext4 |
| Operating system | Ubuntu 24.04, Linux 6.18 |
| Java | OpenJDK 25.0.5, application started with `-Xmx128m` |
| PostgreSQL | 16.15 on the same host |
| Application | DataOrbit 1.0.0, built from `main` at `a37d165` with `mvn -f backend/pom.xml package -DskipTests` |
| Client | Python 3 `http.client` on the same host, over loopback, streaming bodies in 1 MiB chunks |
| Date | 2026-12-12 |

Everything ran on one machine, so network cost is loopback only. A laptop or a different disk will give different absolute numbers; that is why section 4 compares v2 with V1 **on the same machine**, not with these absolute values.

### 1.2 Workloads

1. Generate valid CSV files of exactly 1,000,000, 10,000,000, 100,000,000 and 250,000,000 bytes, one invalid 10,000,000-byte file, and a 1,000-byte file (`generate_csv.py`). Five columns: integer, short text, decimal, date, text.
2. Start the backend on an empty database and storage root with `-Xmx128m`.
3. `v1_bench.py sizes`: for each file, three runs of initialize, upload (`PUT .../content`), Execute (synchronous), and download with SHA-256 and byte-count check.
4. `v1_bench.py small 500`: 500 sequential ingests of the 1,000-byte file (initialize, upload, Execute).
5. `v1_bench.py latency`: 500 sequential calls to each read endpoint, with 519 datasets in the database.
6. `v1_bench.py concurrent 4`: four parallel ingests of the 10 MB file, then 16 clients each making 100 status calls.
7. Peak resident memory (`VmHWM`) of the backend process after all runs.
8. The V1 `large-file` profile: `mvn -f backend/pom.xml -pl dataorbit-app -am -P large-file verify -Dtest=LargeFileEndToEndTest -Dsurefire.failIfNoSpecifiedTests=false`, which records peak heap for a 250 MB file with application and client sharing one 128 MiB heap.

To repeat a run: start a V1 backend as in `docs/setup.md` with `-Xmx128m` and an empty database and root, run `generate_csv.py`, then the four `v1_bench.py` modes in this order.

## 2. V1 baseline

### 2.1 File sizes (three runs each, seconds)

| File | Upload | Execute | Download | Result |
|---|---|---|---|---|
| 1 MB valid | 0.035, 0.014, 0.016 | 0.092, 0.041, 0.034 | 0.013, 0.007, 0.008 | STORED, HOT |
| 10 MB valid | 0.043, 0.040, 0.041 | 0.136, 0.146, 0.094 | 0.016, 0.014, 0.016 | STORED, HOT |
| 100 MB valid | 0.296, 0.208, 0.213 | 0.884, 0.854, 0.817 | 0.084, 0.087, 0.099 | STORED, WARM |
| 250 MB valid | 0.486, 0.465, 0.551 | 2.054, 2.190, 2.141 | 0.210, 0.224, 0.200 | STORED, COLD |
| 10 MB invalid | 0.028, 0.033, 0.031 | 0.086, 0.043, 0.057 | not downloadable | QUARANTINED |

Derived throughput at 250 MB (median run): upload about 510 MB/s, Execute (streaming validation, classification and verified copy) about 117 MB/s, download about 1.19 GB/s. At 100 MB: Execute about 117 MB/s. Execute time grows linearly with size from 10 MB up.

### 2.2 Large file under a capped heap

`LargeFileEndToEndTest`, 250,000,000 bytes, application and test client sharing a 128 MiB heap:

| Measure | Value |
|---|---|
| Peak heap used (sum of pool peaks, an upper bound) | 74.9 MiB |
| GC | 87 collections, 244 ms in total |
| Upload / Execute / download | 1.3 s / 2.0 s / 0.7 s (in-JVM client, so slower upload than the external client) |

The backend run of section 2.1, with `-Xmx128m`, peaked at **259 MiB resident** (`VmHWM` 264,928 KiB) after all workloads: heap plus metaspace, threads, code cache and direct buffers.

### 2.3 Small files and API latency

500 sequential 1,000-byte ingests: **49.5 ingests per second**, 16.4 ms median and 24.8 ms p95 for initialize, upload and Execute together.

Read latency, 500 sequential calls each, 519 datasets in the database (milliseconds):

| Endpoint | p50 | p95 | p99 | max |
|---|---|---|---|---|
| `GET /api/v1/version` | 0.69 | 0.95 | 1.02 | 5.16 |
| `GET /api/v1/datasets?size=50` (list page) | 1.93 | 2.42 | 4.32 | 12.79 |
| `GET /api/v1/datasets/{id}` | 1.02 | 1.37 | 3.61 | 4.72 |
| `GET /api/v1/datasets/{id}/status` | 1.10 | 1.44 | 1.53 | 4.40 |
| `GET /api/v1/datasets/{id}/jobs` | 1.35 | 2.13 | 2.96 | 10.22 |
| `GET /api/v1/datasets/{id}/events?size=50` | 1.42 | 1.84 | 2.13 | 3.54 |

### 2.4 Concurrency

- Four parallel ingests of 10 MB: 0.27 s wall time, slowest upload 0.06 s, slowest Execute 0.20 s, about 147 MB/s together.
- 16 clients reading status at once, 100 calls each: median of the clients' p50 11.8 ms, worst client p95 26.6 ms.

### 2.5 Startup

`Started DataOrbitApplication in 3.438 seconds` on an empty database (Flyway already applied); the version endpoint answered 4.05 s after the process started.

## 3. What changes in v2

The budgets allow for work v2 adds on purpose: session and permission checks on every request (one or two indexed queries), the outbox row in every state-changing transaction, asynchronous jobs instead of a synchronous Execute, schema detection, basic profiling and default quality rules during ingestion, lineage and catalog rows in the finalize transaction, and DuckDB for pipelines. Each budget names the V1 measurement it starts from and the factor allowed for that added work.

## 4. v2 budgets

All budgets are measured on the reference machine class of section 1.1 (4 vCPU, at least 8 GiB RAM, local SSD) and, for the relative rule, against V1 1.0.0 on the same machine in the same run.

**General rule:** for any workload V1 also performs (upload, ingest of a valid file, download, reading a status), v2 may not be more than **25 % slower than V1 on the same machine**, unless a budget below allows more for named extra work.

### 4.1 API latency

| Budget | Derived from | Value |
|---|---|---|
| Single-resource read (`GET` asset, version, job, ingestion request), single client, warm | V1 item reads p95 1.4 to 2.1 ms (2.3); v2 adds session and permission lookups | p95 ≤ 15 ms, p99 ≤ 50 ms |
| List page of 50 with filters, single client, 10,000 rows in the workspace | V1 list page p95 2.4 ms at 519 rows (2.3) | p95 ≤ 30 ms, p99 ≤ 100 ms |
| Reads under load, 16 concurrent clients | V1 worst-client p95 26.6 ms (2.4) | p95 ≤ 50 ms |
| State-changing request that only writes rows (create asset, submit, cancel) | V1 initialize is part of the 16.4 ms small ingest (2.3) | p95 ≤ 50 ms |

### 4.2 Upload, ingestion and download

| Budget | Derived from | Value |
|---|---|---|
| Upload throughput, 100 to 250 MB, external client | V1 about 510 MB/s at 250 MB (2.1) | ≥ 150 MB/s; and within the 25 % rule |
| Ingestion of a valid 250 MB CSV without quality rules (validate with declared dialect, detect schema, classify, verified copy, register version), from submit to `SUCCEEDED` | V1 Execute 2.05 to 2.19 s (2.1) | ≤ 3.0 s (1.4 × V1, for schema detection and the asynchronous dispatch) |
| Ingestion of a valid 250 MB CSV with basic profiling and up to 10 default quality rules | V1 Execute, plus one extra streaming pass | ≤ 6.0 s (about 2.8 × V1) |
| Small file (1 KB), end to end through the API until the job is `SUCCEEDED`, sequential | V1 16.4 ms median, 24.8 ms p95, 49.5 per second (2.3) | p95 ≤ 100 ms; ≥ 15 ingests per second |
| Four parallel 10 MB ingestions | V1 0.27 s wall (2.4) | ≤ 1.0 s wall |
| Download of a 250 MB version | V1 0.20 to 0.22 s (2.1) | ≤ 0.5 s (≥ 500 MB/s) |
| Invalid file quarantine (10 MB) | V1 Execute 0.04 to 0.09 s (2.1) | ≤ 0.25 s |

### 4.3 Memory and startup

| Budget | Derived from | Value |
|---|---|---|
| Heap for a 250 MB upload, ingestion and download | V1 peak heap 74.9 MiB under a 128 MiB cap (2.2) | Passes with `-Xmx256m` and peak heap ≤ 160 MiB. The cap doubles for the extra in-process components; the peak budget keeps the stream-everything rule honest (no step may scale with file size) |
| Resident memory of the backend during ingestion workloads | V1 259 MiB RSS with `-Xmx128m` (2.2) | ≤ 512 MiB with `-Xmx256m` |
| Startup on an empty, migrated database | V1 3.4 s (2.5) | ≤ 10 s (about 20 modules instead of 9, plus the outbox relay and executor) |

### 4.4 Provisional budgets (no V1 equivalent)

| Area | Provisional budget | How it becomes final |
|---|---|---|
| Catalog metadata search (name, tags, owner, type) | p95 ≤ 100 ms for a page of 50 over 10,000 assets and 100,000 versions in one workspace | Measured in M2 (#106): p95 19.8 ms over seven query shapes (`M2AcceptanceTest`, v2 test report); the budget stays at 100 ms and the 25 % rule applies to later changes against 19.8 ms |
| Pipeline run overhead (planning, dispatch, step bookkeeping, output registration) | ≤ 500 ms per node beyond the engine's own time | Measured in M4 (#118): median 25.1 ms per node on a 10-node native pipeline over a 1 MB CSV (`M4AcceptanceTest`, v2 test report); the budget stays at 500 ms and the 25 % rule applies to later changes against 25.1 ms |
| DuckDB SQL on a 250 MB CSV input (scan, filter, group by into Parquet) | Final (M4, #118): ≤ 15 s from run request to `SUCCEEDED`, with DuckDB `memory_limit` at 512 MiB and process RSS ≤ 1.25 GiB | Measured in M4 (`V2LargeFilePipelineTest`): 11.9 s and 887 MiB peak RSS. Loading the CSV input through its format's strict reader into DuckDB takes 11.0 s of it and the query itself under 1 s, so the provisional 10 s is replaced by the measurement plus the 25 % margin. In M6 the CSV load hands text values by column position to DuckDB's appender, and the run takes 8.7 s (peak RSS 915 MiB; v2 test report, M6) |
| Live update delay (commit to WebSocket message) | p95 ≤ 1 s | M1: outbox relay measured with 16 connected clients |
| Lineage graph query (upstream and downstream, depth 5) | p95 ≤ 200 ms over 10,000 edges | Measured in M5 (#119): p95 12.6 ms through `GET .../lineage?depth=5` over 10,001 generated edges (`LineageApiTest`, `target/lineage-budget-report.txt`); the budget stays at 200 ms and the 25 % rule applies to later changes against the measurement |
| Overview page reads (`GET .../overview`, and the five latest ingestions and failed jobs) | Single-resource read budget for the overview (p95 ≤ 15 ms, p99 ≤ 50 ms) and list budget for the two lists (p95 ≤ 30 ms) | Measured in M5 (#122) over 21,900 recorded counter changes (365 days, 30 counters, two workspaces): overview p95 7.9 ms, p99 9.5 ms; lists p95 3.6 ms and 4.9 ms (`OverviewApiTest`, `target/overview-budget-report.txt`) |
| Database queries per request | Constant per endpoint (no N+1); at most 10 for any read | M1 onward: a test counts statements per endpoint |

## 5. When budgets are checked

- **Each milestone** that touches a measured path re-runs the relevant workload with the same tools (adapted to `/api/v2`) and records the numbers in its pull request. A result outside a budget is a defect to fix or a documented, reviewed budget change, never ignored.
- **The `large-file` profile** stays opt-in (`-P large-file`) and is extended in M3 to the v2 ingestion path with `-Xmx256m`.
- **M6** runs the full set for the release (book 8.14): V1 1.0.0 and the v2 release candidate on the same machine, both recorded in the v2 test report. Performance tests do not run in CI, where shared runners make timings too noisy to compare.
- Profiling (book 8.10) is used when a budget fails, to find the real cost before changing code.
