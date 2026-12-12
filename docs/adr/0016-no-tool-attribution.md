# ADR-0016: No tool attribution in the project

- Status: Accepted
- Date: 2026-12-12
- Book references: [v2 engineering book](../book/v2/DataOrbit-v2-Engineering-Book.md) section 10.15; Appendix A entry 76

## Context

Tools that help write code, documentation or GitHub content (editors, generators, AI assistants) often add their own markers: co-author trailers, "generated with" footers, session links, bot identities. The project's history and records should show its authorship consistently.

## Decision

- All contributions are authored and committed under the `rakshitsharma0402` GitHub identity.
- No tool leaves an attribution or watermark anywhere in the project: no co-author or session trailers in commit messages; no "generated with" footers, tool names or session links in pull requests, issues, comments or reviews; no tool identity as commit author or committer; no tool attribution in repository files, documentation or release notes.
- Content is written impersonally, without naming who decided or addressing anyone in the second person.

## Alternatives considered

Allowing tool trailers for transparency was rejected: the identity under which work is reviewed and merged is the accountable one, and tool markers add noise to history and records.

## Consequences

Contributors configure their tools so that no markers are added, and remove any that appear before pushing.

## Verification

Before a release, the commit log and the release notes are checked for trailers and footers.
