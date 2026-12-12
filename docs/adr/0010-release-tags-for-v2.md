# ADR-0010: Only `v2.0.0` is tagged for v2

- Status: Accepted
- Date: 2026-12-12
- Book references: [v2 engineering book](../book/v2/DataOrbit-v2-Engineering-Book.md) section 10.9; Appendix A entry 70
- Extends: [ADR-0005](0005-versioning-and-release-mapping.md)

## Context

ADR-0005 mapped V1 milestones to releases and, after its amendment, tagged only `v1.0.0`. It left the mapping of later majors to be confirmed when each was planned.

## Decision

- v2 follows the same rule as V1 after the ADR-0005 amendment: **`v2.0.0` is the only v2 tag.** Milestones M0 to M6 and the release candidate are not tagged and have no GitHub Release.
- During development the Maven `${revision}` and the frontend version are `2.0.0-SNAPSHOT`; the release pull request sets `2.0.0` and updates `CHANGELOG.md`.
- `v2.0.0` is created only when the release requirements of book section 10.12 are met. No date is promised.
- Patches after the release are `v2.0.x`, compatible features `v2.x.0`, as ADR-0005 already states for V1. v3 is expected to follow the same single-tag rule, confirmed when v3 is planned.

## Alternatives considered

- **Release candidate tags (`v2.0.0-rc.1`).** Rejected: the V1 experience showed the untagged candidate was enough, and fewer tags keep the release list clear.
- **A tag per milestone.** Rejected: milestones are progress markers with acceptance evidence, not releases.

## Consequences

The changelog's `Unreleased` section and the GitHub milestones carry v2 progress until `v2.0.0`.

## Verification

The M6 release pull request sets the version and changelog together; the tag list shows `v1.0.0` and then `v2.0.0` only.
