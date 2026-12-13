# ADR-0019: Ingestion upload objects in the workspace layout

- Status: Accepted
- Date: 2026-12-12
- Labels: `architecture change`
- Book references: [v2 engineering book](../book/v2/DataOrbit-v2-Engineering-Book.md) sections 4.4, 5.2, 5.3
- Specifications: [02 Domain contracts](../design/v2/02-contracts-and-ownership.md) sections 2.5 and 2.9, [03 Data model](../design/v2/03-data-model.md) section 3.5
- Builds on: [ADR-0003](0003-upload-attempt-attribution-in-object-key.md), [ADR-0018](0018-storage-contract-v2.md)
- Issue: #108

## Context

v2 ingestion keeps the V1 three-phase upload: initialize, stream the bytes to an attempt-owned staging object, then process them in a job. The V1 `stage` operation names staging objects by dataset (`staging/<datasetId>/...`), outside the workspace layout of ADR-0018, and ingestion requests are not V1 datasets. The workspace objects of ADR-0018 cover asset versions and job artifacts, but an upload exists before any job does.

## Decision

`WorkspaceObject` gains a third kind, `IngestionUploadObject(workspaceId, requestId, uploadAttemptId)`, with the key

`workspaces/<workspaceId>/ingestion/<requestId>/uploads/<uploadAttemptId>/content`

It is written with the existing `write` operation (counted bytes, SHA-256, `.part` then finalize without overwrite), inspected with `inspectObject` and removed with `remove` (verified size and SHA-256). **No operation is added**: the storage port keeps the ten operations of ADR-0018.

The rest of an ingestion uses the existing kinds:

- A valid file becomes an `AssetVersionObject` whose version ID is the job attempt's key, so a retry never reuses an earlier attempt's object (ADR-0003, generalized).
- An invalid file is copied to a `JobArtifactObject` named `quarantine` under the job attempt.
- The staged upload is removed by a `STAGING_CLEANUP` task only after the finalize transaction commits, and an expired quarantine object by a `QUARANTINE_EXPIRY` task; both use `remove` with the recorded size and SHA-256.

**Keys are part of the contract.** `WorkspaceObject.objectKey()` returns the key of each kind (the layouts of ADR-0018 and the one above, unchanged), and the local adapter uses it. Recovery needs it: when an attempt's owner is gone (ADR-0002 proves it), ingestion must name the objects that attempt may have finalized before any reference to them was recorded, and inspect them with `inspectObject`. Only finalized keys are inspected: a leftover temporary `.part` object of a dead writer is never finalized or referenced, and blocks nothing, because a new attempt writes under a new key.

## Alternatives considered

- **Reuse the V1 `stage` operation with the request ID as dataset ID.** Rejected: the object would sit outside `workspaces/<workspaceId>/`, so workspace export and deletion (M5, M6) would have to know a second layout for new data.
- **Keep key building private to the adapter.** Rejected: reconciliation could then never prove that an abandoned attempt left nothing, and every interrupted upload or job would need a review.
- **Write the upload as a job artifact.** Rejected: no job exists while the bytes arrive, and an ingestion request may never be submitted.

## Consequences

- `StorageApiBoundaryTest` lists the new type among the contract types; the ten-operation check is unchanged.
- The user's filename is still never part of a key.

## Verification

- `LocalStorageServiceWorkspaceObjectsTest` writes, keys and removes an ingestion upload.
- The ingestion tests of #108 cover staging, recovery and cleanup through these objects.
