# Verification matrix

> **V1 record.** This matrix is the evidence of V1 1.0.0 and is kept unchanged as history. The V1 end-to-end tests it names (the `/api/v1` upload, execute, status, maintenance, reconciliation, drill and security tests in `dataorbit-app`) were removed with `/api/v1` in v2 M6 (#125); the CSV conformance tests moved from `validation` to `formats`. The v2 evidence is in [the v2 test report](v2-test-report.md).

This page maps every test ID in handbook chapter 25 (verification catalog) and every drill card in chapter 29 (failure injection and recovery) to the automated tests that demonstrate it. It is the evidence index for Milestone 7.

All tests run in CI on every pull request: `mvn -f backend/pom.xml verify` (job `backend`) and `npm --prefix frontend test` (job `frontend`). Backend test classes live under `backend/<module>/src/test/java/io/github/rakshitsharma0402/dataorbit/`. Test methods carry the handbook ID as a prefix (`upl02_...`, `drill05_...`) where one applies, so `grep -rn "void upl02_" backend` finds them.

Keep this page current: when a test that is listed here is renamed or removed, update its row in the same pull request.

## Chapter 25: verification catalog

### CSV conformance

The `CSV-*` rows run as fixtures: raw bytes in `backend/validation/src/test/resources/csv-conformance/`, each with its SHA-256 in `expected.tsv` and its expected verdict and issues. `CsvConformanceTest` runs every fixture, and also checks that every `CSV-*` ID below has at least one fixture (the catalog of IDs per fixture is in `CsvFixtures`).

| Test ID | Scenario | Tests |
|---|---|---|
| CSV-ENC-01 | Malformed UTF-8 | `validation`: `CsvConformanceTest` (fixtures tagged CSV-ENC-01); `BoundedMemoryTest.invalidUtf8After100MbIsReportedAtItsLine` |
| CSV-BOM-02 | Single leading BOM | `validation`: `CsvConformanceTest` (CSV-BOM-02 fixtures) |
| CSV-HDR-03 | Case/NFC equivalent headers | `validation`: `CsvConformanceTest` (CSV-HDR-03 fixtures); `HeaderKeysTest` |
| CSV-HDR-04 | Header-only file | `validation`: `CsvConformanceTest` (fixtures whose expected issues include `NO_DATA_RECORDS`); `ValidationIssueCodeTest` (the warning's severity) |
| CSV-QUO-05 | Stray/boundary quotes | `validation`: `CsvConformanceTest` (CSV-QUO-05 fixtures); `BoundedMemoryTest.anUnterminatedQuoteOver250MbStopsAtTheField` |
| CSV-LIN-06 | Mixed line endings; quoted newline | `validation`: `CsvConformanceTest` (CSV-LIN-06 fixtures) |
| CSV-LIM-07 | Field UTF-16 limit ±1 | `validation`: `CsvConformanceTest` (CSV-LIM-07 fixtures); `BoundedMemoryTest.aSingle250MbFieldStopsAtTheField` |
| CSV-LIM-08 | Logical raw-byte limit ±1 | `validation`: `CsvConformanceTest` (CSV-LIM-08 fixtures); `BoundedMemoryTest.a250MbRecordOfLegalFieldsStopsAtTheRecordLimit` |
| CSV-COL-09 | Trailing fields and column cap ±1 | `validation`: `CsvConformanceTest` (CSV-COL-09 fixtures); `BoundedMemoryTest.aValid50MbFileWithTheMaximumOfColumnsCompletes` |
| CSV-DIA-10 | Error/warning issue budget | `validation`: `CsvConformanceTest` (CSV-DIA-10 fixtures); `IssueCollectorTest` (error priority); `StrictCsvFileValidatorTest` (read failure); `ValidationResultTest`; `BoundedMemoryTest.a250MbFileOfBrokenRowsStopsOnceTheReportIsFull` |

Bounded memory: `BoundedMemoryTest` (`@Tag("bounded-memory")`) runs the validator in a separate JVM capped at `-Xmx64m` on generated inputs of up to 250 MB, and first checks that the cap is really in force (`theHeapIsReallyCapped`).

### Classification, storage, uploads, jobs, database, maintenance, API, UI

| Test ID | Scenario | Tests |
|---|---|---|
| CLS-01 | Tier boundaries ±1 byte | `classification`: `ThresholdDatasetClassifierTest.cls01_*` |
| CLS-02 | Null/mismatched identity | `classification`: `ThresholdDatasetClassifierTest.cls02_*`, `ClassificationContractsTest.cls02_*` |
| CLS-03 | Policy revision changes on restart | `dataorbit-app`: `ClassificationPolicyRevisionTest.cls03_aRestartWithChangedThresholdsAddsARevisionAndLeavesHistoryExact` |
| STO-01 | Streaming stage + checksum | `storage-local`: `LocalStorageServiceStageTest.sto01_*` |
| STO-02 | Verified transfer interrupted | `storage-local`: `LocalStorageServiceTransferTest.sto02_*`; end to end: `DrillCardsEndToEndTest.drill07_*`, `drill08_*` |
| STO-03 | Quarantine verification failure | `storage-local`: `LocalStorageServiceQuarantineTest.sto03_*` |
| STO-04 | Repeat authorized cleanup | `storage-local`: `LocalStorageServiceCleanupTest.sto04_*` |
| UPL-01 | Concurrent PUT attempts | `dataorbit-app`: `UploadEndToEndTest.upl01_aConcurrentPutWhileTheFirstIsStreamingIs409`, `JdbcUploadCommandsTest.upl01_concurrentClaimsForOneDatasetLetExactlyOneWin` |
| UPL-02 | Old attempt completion after restart | `dataorbit-app`: `JdbcUploadCommandsTest.upl02_aStaleAttemptOrAnotherRunChangesNothing`, `upl02_aCompletedAttemptCannotCommitTwiceOrBeReleased`; restart path: `ReconciliationEndToEndTest` (interrupted uploads become `RECOVERY_REQUIRED`) |
| UPL-03 | Ambiguous staging evidence | `dataorbit-app`: `UploadEndToEndTest.upl03_stagedButNotRecordedIs500KeepsTheBytesAndRequiresRecovery`; `ingestion`: `DefaultIngestionServiceTest.upl03_*` |
| JOB-01 | Concurrent Execute calls | `dataorbit-app`: `ExecuteEndToEndTest.job01_*`, `JdbcJobCommandsTest.job01_*` |
| JOB-02 | Crash after verified copy | `dataorbit-app`: `ReconciliationEndToEndTest.job02_*` |
| DB-01 | Fail midway through final transaction | `dataorbit-app`: `JdbcJobCommandsTest.db01_*` |
| DB-02 | State/event transition failure | `dataorbit-app`: `JdbcJobCommandsTest.db02_*` |
| MNT-01 | Expire precisely after seven days | `dataorbit-app`: `MaintenanceEndToEndTest.mnt01_*`; `workflow`: `DefaultMaintenanceServiceTest.mnt01_*` |
| MNT-02 | Crash after deletion before DB update | `dataorbit-app`: `MaintenanceEndToEndTest.mnt02_*`; `workflow`: `DefaultMaintenanceServiceTest.mnt02_*` |
| API-01 | HTTP error taxonomy and 413 | `dataorbit-app`: `UploadApiContractTest` (whole class: 400, 404, 409, 413, 415 and the stable error envelope); `UploadEndToEndTest.anOversizedPutIs413ReleasesTheClaimAndStoresNothing` |
| API-02 | Download eligibility and stream close | `dataorbit-app`: `StatusEndpointsTest.api02_*` |
| UI-01 | Poll cleanup and lost Execute response | `frontend`: `src/hooks/useDatasetStatus.test.tsx` ("UI-01: ..." cases), `src/components/DatasetPanel.test.tsx` ("UI-01: after a lost Execute response ..."), `src/components/ProcessingActions.test.tsx` |
| OPS-01 | Backup/restore rehearsal | Scripted procedure and rehearsal, not a unit test: `scripts/backup.sh`, `scripts/restore.sh` and `scripts/verify-restore.sh`; the recorded rehearsal (including a detected mismatch) is in `docs/operations/backup-and-restore.md`. |

## Chapter 29: drill cards

Every drill uses a throwaway PostgreSQL schema or the `dataorbit_test` database and a temporary storage root; none touches real data. Drills 1 and 5 to 8 are in `DrillCardsEndToEndTest` (`dataorbit-app`), which runs the real application and injects faults by changing the storage tree under it or by assembling the real workflow with one faulty collaborator. Drills 5 and 7 also show that the preserved evidence lets a later retry finish.

| # | Drill card | Tests | What the test checks |
|---|---|---|---|
| 1 | Upload stream ends early | `DrillCardsEndToEndTest.drill01_anUploadStreamThatEndsEarlyIsNeverStaged` | A PUT whose body stops short over a raw socket: never `STAGED`, no finalized staging object, no `UPLOAD_STAGED` event; when nothing is left the claim is released and a fresh PUT succeeds, otherwise `RECOVERY_REQUIRED` |
| 2 | Oversize stream exceeds cap | `UploadEndToEndTest.anOversizedPutIs413ReleasesTheClaimAndStoresNothing`; `UploadApiContractTest.aDeclaredSizeOverTheMaximumIs413AndCreatesNothing` | 413 with a stable code, nothing stored, nothing quarantined as malformed CSV |
| 3 | Upload finalized before DB write | `UploadEndToEndTest.upl03_*`; `DefaultIngestionServiceTest.upl03_*` | `RECOVERY_REQUIRED`, staged bytes kept, no overwrite |
| 4 | Old upload owner resumes | `JdbcUploadCommandsTest.upl02_*`; `ReconciliationEndToEndTest` (interrupted uploads) | A stale attempt or a previous run changes nothing |
| 5 | Validation read fails | `DrillCardsEndToEndTest.drill05_aValidationReadFailureFailsTheJobWithoutQuarantine` | Job `FAILED`, dataset not quarantined, staged bytes intact; retry completes |
| 6 | Classifier fails | `DrillCardsEndToEndTest.drill06_aClassifierDefectFailsTheJobWithNoFallbackTier` | Job `FAILED`, no tier chosen by default, nothing copied, staged bytes intact |
| 7 | Destination copy fails | `DrillCardsEndToEndTest.drill07_aDestinationCopyFailurePreservesTheSourceAndNeverCommitsStored`; `LocalStorageServiceTransferTest.sto02_*` | Source preserved with its SHA-256, never `STORED`; retry completes |
| 8 | Destination checksum mismatches | `DrillCardsEndToEndTest.drill08_aCopyWhoseChecksumDoesNotMatchIsNeverFinalizedAndStagingStays`; `LocalStorageServiceTransferTest.sto02_aCorruptedDestinationIsRejectedAndNeverReportedAsRetained`; `LocalStorageServiceQuarantineTest.sto03_*` | Job `FAILED`, no `JOB_COMPLETED` event, staged source kept, no cleanup task, never `STORED` |
| 9 | DB final transaction fails | `JdbcJobCommandsTest.db01_*`, `db02_*` | Every SQL fact of the final commit rolls back together |
| 10 | Crash after DB commit | `ReconciliationEndToEndTest.afterTheFinalCommitBeforeCleanup_theCompletedJobStaysCompletedAndMaintenanceCleansUp` | The completed job stays completed; maintenance finishes the cleanup |
| 11 | Quarantine deletion interrupted | `MaintenanceEndToEndTest.mnt02_*`; `DefaultMaintenanceServiceTest.mnt02_*` | Evidence-based `EXPIRED` recovery; a missing object without recorded intent is never marked expired |
| 12 | Unclear recovery evidence | `ReconciliationEndToEndTest.ambiguousEvidence_*` | Retry blocked for review, every object kept |

## Chapter 17: security defaults

The threat table in chapter 17 is covered by `SecurityEndToEndTest` (`dataorbit-app`) together with the storage-local path and symlink tests, `CorsTest` and `RuntimeOwnershipTest`. The claim-by-claim mapping and the review findings are in `docs/testing/security-review.md`.
