# ADR-0018: Storage contract v2: workspace objects and verified removal

- Status: Accepted
- Date: 2026-12-12
- Labels: `architecture change`
- Book references: [v2 engineering book](../book/v2/DataOrbit-v2-Engineering-Book.md) sections 4.9, 5.12, 7.7
- Specifications: [01 Module map](../design/v2/01-module-map.md) section 5, [02 Domain contracts](../design/v2/02-contracts-and-ownership.md) section 2.9, [03 Data model](../design/v2/03-data-model.md) section 3.2, [07 V1 migration](../design/v2/07-v1-migration.md) section 3.1
- Issue: #101

## Context

V1 approved exactly seven storage operations (handbook chapters 10 and 27), all scoped to one dataset: stage, open, transfer, quarantine, staging cleanup, quarantine removal and inspection. `StorageApiBoundaryTest` fails when the set changes, because the set is an approved invariant.

v2 stores asset versions inside workspaces, will store job artifacts (M4: pipeline outputs, reports), and deletes versions after a retention window (book 5.12). None of the seven operations can write a version, and the only removals are tied to a V1 dataset's staging or quarantine object. Specification 07 also requires V1 objects to stay readable, removable with evidence and inspectable after the migration, beside the new layout.

## Decision

The operation set grows from seven to ten. The seven V1 operations are unchanged in signature and behaviour. Three operations are added:

| Operation | What it does | Checksum guarantee | Traversal guarantee |
|---|---|---|---|
| `write(ObjectWriteRequest, InputStream)` | Streams a new workspace object (an asset version or a job artifact) into a temporary `.part` object, counting bytes against the request's cap and computing SHA-256 as they arrive, forces it to disk, then finalizes it under its final key without ever overwriting | Returns the size and SHA-256 of exactly the bytes written; a finalized key always means a complete write | The key is built by the adapter from identifiers only (`WorkspaceObject`), never from a filename; the adapter's segment-by-segment resolution refuses symbolic links and anything outside the root |
| `remove(VerifiedRemovalRequest)` | Removes one finalized object, only when its size and SHA-256 match the request's evidence | Reads the whole object and compares size and SHA-256 before deleting; any mismatch, unreadable object or non-regular file is refused and left in place. An absent object is `ALREADY_ABSENT` (nothing is deleted) | Accepted only for workspace objects and the V1 retained areas (`hot`, `warm`, `cold`, `quarantine`); V1 staging objects keep their stricter `cleanupStaging` rule; `.part` objects and symbolic links are refused |
| `inspectObject(ObjectInspectionRequest)` | Reports evidence for one object: finalized with size and SHA-256, missing, temporary or unreadable | Measures the object by reading it in full; never changes anything | Same resolution as every other operation, for both layouts |

**Workspace-prefixed keys.** New objects get keys under `workspaces/<workspaceId>/`:

- Asset version: `workspaces/<workspaceId>/assets/<assetId>/versions/<versionId>/content`
- Job artifact: `workspaces/<workspaceId>/jobs/<jobId>/<attemptId>/<artifactName>`, where the artifact name is a short lowercase token (`[a-z0-9][a-z0-9_-]{0,63}`) chosen by code, never by a user. The attempt in the key keeps ADR-0003's attribution for retries (specification 04, section 6).

Keys stay opaque to every module except `storage-local`; callers store the returned `StorageReference`.

**V1 keys stay readable.** `open` and `inspectObject` accept V1 keys (`staging/`, `hot/`, `warm/`, `cold/`, `quarantine/`) and `remove` accepts the V1 retained areas, with the same traversal and symlink checks. Nothing moves on disk.

**Tier is metadata.** A version's storage tier (HOT, WARM or COLD, chosen by the classification policy) is recorded with the version in the catalog, not encoded in its key. A version's bytes never move after they are written (specification 03, section 3.2), so the key does not need to change when a later policy would choose another tier.

**Removal never decides eligibility.** The caller (the catalog's purge task for versions) decides that an object may be removed and passes the size and SHA-256 it recorded. Storage only refuses when the evidence does not match.

## Alternatives considered

- **A separate operation per object kind** (`storeVersion`, `storeArtifact`, `removeVersion`, ...). Rejected: the same write and removal protocol would be repeated per kind; one operation with a typed target keeps one protocol and one set of tests.
- **Stage first, then a verified transfer into a tier directory, as V1 does.** Rejected for v2 objects: the extra copy only served V1's tier directories. `write` keeps the same guarantees (counted bytes, SHA-256 while streaming, `.part` then a no-overwrite finalize).
- **Generic removal for every key, including V1 staging.** Rejected: V1 staging cleanup must first verify the retained copy; that rule stays with `cleanupStaging`.

## Consequences

- `StorageApiBoundaryTest` lists the ten operations; adding another needs a new ADR.
- Two versions can never share an object: the version ID is part of the key, and the catalog's `(storage_provider, storage_object_key)` constraint enforces it again.
- A crash between `write` and the caller's finalize transaction leaves an unregistered object under the workspace prefix. It holds no user data the platform has accepted; `inspectObject` reports it, and reconciliation of unregistered workspace objects is added with the review queue (M3).

## Verification

- `StorageApiBoundaryTest`: exactly the ten operations; no `Path` or `File` in any public contract.
- `storage-local` tests for `write`, `remove` and `inspectObject`: counted bytes and the cap, no overwrite, `.part` removal on failure, size and SHA-256 checks before deletion, refusal on mismatch, traversal and symbolic-link escapes refused for both key layouts, V1 objects readable, removable (retained areas) and inspectable.
