# Known limitations of DataOrbit V1

DataOrbit V1 is a local, single-user system (handbook chapters 1 and 17). The limitations below are known and accepted for V1. None is a safety defect: in every case bytes are kept and the state shown is the true one. Each entry gives its impact and the workaround.

Recorded for Milestone 7 on 2026-12-05 (release candidate 0.9.0, published as 1.0.0). Add an entry when a new limitation is found; remove one when a later version lifts it.

## Scope and deployment

| # | Limitation | Impact | Workaround |
|---|---|---|---|
| L1 | No authentication or user accounts. The backend binds a loopback address only and accepts one browser origin. | Anyone who can run programs as you on this computer can use the API. Exposing it to a network is unsafe. | Keep the default loopback settings. Exposing DataOrbit beyond this machine needs a new design review (chapter 17). |
| L2 | One backend per database. The running backend holds the ownership lock (ADR-0002). | A second backend on the same database refuses to start. | Stop the first one, or give the second its own database and storage root. |
| L3 | Local filesystem storage only (provider `local`), one storage root. | No cloud or network storage; tiers HOT, WARM and COLD are folders on the same disk. | Put the storage root on the disk you want; back it up with the database (L9). |
| L4 | Verified on macOS (Apple silicon) and Linux. Windows is not tested. | Paths, the bash scripts in `scripts/` and file locking may behave differently on Windows. | Use macOS or Linux, or WSL on Windows (not verified). |

## Size and content limits

| # | Limitation | Impact | Workaround |
|---|---|---|---|
| L5 | One upload is at most 250,000,000 bytes (`dataorbit.upload.max-bytes`, decimal). A record is at most 4,194,304 bytes, a field at most 1,000,000 UTF-16 code units, a header at most 1,000 columns; at most 100 issues are reported per file. | Larger uploads get `413 UPLOAD_TOO_LARGE`; files over the record, field or column limits are quarantined as invalid; reports of very broken files are truncated (`issuesTruncated`). | Split large files before upload. The limits are settings and can be raised in `application.yml` after measuring memory (`-P large-file`). |
| L6 | Only strict UTF-8 CSV with a comma delimiter (handbook chapter 08 and the conformance workbook). | Files in other encodings or with other delimiters are quarantined as invalid. | Convert the file to UTF-8 CSV with commas first. |
| L7 | The download filename is a sanitized form of the original (separators, control and format characters removed, reserved characters replaced, at most 255 bytes). | The downloaded file's name can differ from the uploaded one. | Rename after download; the original name stays in the dataset details. |

## Operations and recovery

| # | Limitation | Impact | Workaround |
|---|---|---|---|
| L8 | No progress percentage for processing. Only the browser upload shows real progress; processing shows its current step (chapter 15). | Long Execute runs show a step, not a percentage. | Wait for the step to change; the Status refreshes on its own. A 250 MB file takes seconds (`docs/testing/large-file-run.md`). |
| L9 | Backup needs the backend stopped (`scripts/backup.sh` takes the ownership lock). Restore goes only into a new database and storage root; switching to the restored copy is manual. | Short downtime for each backup; no point-in-time recovery between backups. | Schedule backups when you are not using DataOrbit; follow `docs/operations/backup-and-restore.md`. |
| L10 | An upload marked `RECOVERY_REQUIRED` (for example, the bytes were staged but could not be recorded) has no API or UI action to resolve it. Its bytes are kept. | That dataset cannot be executed. | Upload the file again as a new dataset. The kept bytes stay in `staging/` until removed by hand after review. |
| L11 | A job failed for review (ambiguous storage evidence, `retry_blocked`) and a `BLOCKED` maintenance task have no API or UI action to clear them. | Retry is refused for that dataset; the blocked cleanup does not run. All objects are kept. | Upload the file again as a new dataset. Clearing the flag needs a manual review of the objects and the database, by design (chapter 12: never infer safety). |
| L12 | Staged copies of processed files are removed by maintenance on its interval (30 s by default), not at once; quarantined files are removed seven days after quarantine. | Disk use is briefly up to twice the file size; an invalid file cannot be retrieved after seven days. | Keep free disk of at least twice your largest upload. Download nothing from quarantine; fix and re-upload the source file. |
| L13 | A retained object changed on disk outside DataOrbit (for example replaced by a link) is refused for download with the generic `500 INTERNAL_ERROR` rather than a specific code. | The message does not say why; the log line does. Nothing wrong is ever served. | Check the backend log and run `scripts/verify-restore.sh` on the database and storage root. |

## Build and dependencies

| # | Limitation | Impact | Workaround |
|---|---|---|---|
| L14 | Embedded Tomcat is pinned to 11.0.29 in `backend/pom.xml`, ahead of what Spring Boot 4.2.0 manages, for the 2026-11-13 advisories. | The override must be removed when Spring Boot catches up, or it will hold Tomcat back. | Remove `tomcat.version` and its three entries when upgrading to a Spring Boot release that manages 11.0.29 or later. |
| L15 | Dependabot alerts are disabled on the GitHub repository. | New dependency advisories are not reported automatically. | Turn on Dependabot alerts in the repository settings, or run `npm audit` and review the backend dependencies before each release (`docs/testing/security-review.md`). |
| L16 | TypeScript stays on 6.0.x until typescript-eslint supports 7. | No TypeScript 7 features. | None needed for V1. |
| L17 | Two permission tests (an unreadable storage root and an unreadable object) are skipped when the tests run as `root`, because `root` ignores file permissions. | Those two checks run only as a normal user (CI and a developer machine run them). | Run the tests as a normal user. |
