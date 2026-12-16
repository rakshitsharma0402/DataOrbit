# Security and log-hygiene review

> **V1 record.** This review covers V1 and is kept as history. `SecurityEndToEndTest` drove `/api/v1`, which was retired in v2 M6 (#125); the v2 security review and its tests are recorded in [the v2 test report](v2-test-report.md).

Review of DataOrbit V1 against handbook chapter 17 (localhost security and defensive defaults), for issue #70, on 2026-12-05 at version 0.1.0. Every claim below has an automated test; the end-to-end ones are in `SecurityEndToEndTest` (`dataorbit-app`), which runs the real application over HTTP on a temporary schema and storage root in every CI build.

## Claims and evidence

| # | Claim | Evidence |
|---|---|---|
| 1 | A filename is never a path. Traversal (`../../escape.csv`, `a/../../b.csv`), absolute (`/etc/passwd`, `C:\Windows\x.csv`), backslash, percent-encoded and right-to-left-override names are stored, processed and downloaded normally; the object key is always `staging/<datasetId>/...`; every file stays beneath the storage root and nothing appears beside it; the download's `Content-Disposition` is an attachment with no separator, CR/LF or override character. A filename with control characters (CR/LF header or log forging, tab, NUL) is refused at initialize with `400 INVALID_REQUEST`. | `SecurityEndToEndTest.sec01_aTraversalOrAbsoluteFilenameNeverBecomesAPath`; unit level `SafeFilenamesTest`, `ObjectPathsTest` (storage-local) |
| 2 | A dataset ID in a URL is never a path. `..`, encoded `../` and `..\`, non-UUIDs, a non-hex UUID and an encoded NUL, on status, download, upload PUT and Execute, all get 400 or 404 with the error envelope, and nothing is created. | `sec02_aDatasetIdInTheUrlIsNeverUsedAsAPath`; `UploadApiContractTest.aPutWithAnInvalidIdIs400` |
| 3 | A symlink is never followed out of the storage root. With the `hot` tier directory replaced by a link to another directory, Execute fails the job, writes nothing through the link and keeps the staged source. | `sec03_aSymlinkedTierDirectoryIsNeverFollowed`; storage-local symlink tests in `ObjectPathsTest`, `LocalStorageService*Test`, `StorageFailureInjectionTest` |
| 4 | A retained object replaced by a symlink (even to a file with the right bytes) is never served. | `sec04_aRetainedObjectReplacedByASymlinkIsNeverServed` |
| 5 | Cross-origin writes are rejected. `POST` initialize, `PUT` content, `POST` execute and `POST` retry from `http://evil.example.com`, `http://localhost:5173` (not the configured origin) and `null` all get 403 with no `Access-Control-Allow-Origin`, and no dataset, job or event row changes. | `sec05_crossOriginWritesAreRejectedWith403AndChangeNothing`; `CorsTest` (reads, preflight) |
| 6 | Error responses carry only a stable code and a safe message. Malformed JSON, invalid fields, unknown dataset, unknown endpoint, wrong method, a non-downloadable dataset and an internal storage failure: no local path, home directory, stack trace, exception name, SQL, JDBC URL, password, server banner or CSV content in any body. | `sec06_errorResponsesCarryOnlyAStableCodeAndASafeMessage` (also applied to every response in tests 2 to 4) |
| 7 | Logs never contain CSV content or the database password. A marker value placed in CSV cells of a valid and an invalid upload, through upload, Execute (store and quarantine), download, jobs, events and an internal failure that logs a stack trace, never appears in the captured log output; neither does `DATAORBIT_DB_PASSWORD`. Job and event API responses for the invalid file do not contain it either. | `sec07_logsNeverContainCsvContentOrTheDatabasePassword` |
| 8 | Loopback only: the backend binds a literal loopback address and allows exactly one loopback frontend origin, or refuses to start. | `DataOrbitPropertiesTest` and the startup-settings tests (Milestone 4) |
| 9 | One backend owner per database: a second start is rejected. | `RuntimeOwnershipTest` (ADR-0002) |

The log check (7) also showed that no full local path of the storage root appears in the application's own log lines during these runs.

## Findings and resolution

| # | Finding | Severity for V1 | Resolution |
|---|---|---|---|
| F1 | `npm audit`: `cross-spawn` 7.0.6 (critical: command and argument injection on Windows, GHSA-ghv9-86vm-4v8m, GHSA-m6qr-m48x-3xhh, GHSA-w3gc-668g-rf8f) and `minimatch` 11.0.9 (low, GHSA-3924-r96c-gp9w). Both are development-only, pulled in by `eslint` and `typescript-eslint`; `npm audit --omit=dev` reported 0. | Low (dev tooling, not shipped) | Fixed: `npm audit fix` moved the lockfile to `cross-spawn` 7.1.2 and `minimatch` 11.0.10. `package.json` is unchanged. `npm audit` now reports 0 vulnerabilities; typecheck, lint, 53 tests and build pass. |
| F2 | Embedded Tomcat 11.0.27 (managed by Spring Boot 4.2.0, the latest Boot release) is affected by the Apache Tomcat advisories fixed in 11.0.29 on 2026-11-13 (see the [Tomcat 11 security page](https://tomcat.apache.org/security-11.html)). The Important ones concern HTTP/2, the RewriteValve, the ExpiresFilter and OpenWebBeans; DataOrbit enables none of these, so none is reachable, but there is no reason to ship an affected version. | Low (not reachable in V1's configuration) | Fixed: `backend/pom.xml` pins `tomcat-embed-core`, `-el` and `-websocket` to 11.0.29 ahead of the Spring Boot BOM, with a comment to remove the override once Boot manages 11.0.29 or later. Full `mvn verify` passes. |
| F3 | A retained object that was tampered with on disk (replaced by a symlink) is refused, but the download answers with the generic `500 INTERNAL_ERROR` and logs a stack trace, rather than a specific code. | Informational | Accepted for V1: the behaviour is safe (nothing served, no detail leaked) and the log line names the cause. Recorded as a known limitation for the test report. |

## Dependency review method

- Frontend: `npm audit` (full and `--omit=dev`) against the npm advisory database.
- Backend: Dependabot alerts are disabled on the repository, and the OSV and GitHub global advisory APIs were not reachable from the review environment. The runtime jars in the packaged application (Spring Boot 4.2.0 and its managed libraries, FastCSV 4.4.1) were compared with the latest releases on Maven Central, and the vendors' security pages were read for each library that had a newer release: Tomcat (F2), the PostgreSQL JDBC driver (42.7.14 is the fixed version of its latest advisories; [pgjdbc security](https://jdbc.postgresql.org/security)), and logback (1.6.7 and 1.6.8 contain no security fixes; [logback news](https://logback.qos.ch/news.html)). Spring Framework 7.1.0, HikariCP 7.1.0, SnakeYAML 2.7 and FastCSV 4.4.1 are the latest releases.
- Recommendation: turn on Dependabot alerts for the repository (Settings, Code security) so new advisories are reported automatically. This is a repository setting, left to the owner.

## Outside V1

Authentication, roles, TLS, remote hosting and antivirus scanning are out of scope for V1 (handbook chapter 17). Exposing the backend beyond loopback changes the threat model and needs a new design review.
