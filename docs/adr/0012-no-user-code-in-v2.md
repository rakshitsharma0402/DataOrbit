# ADR-0012: No user-written code runs in v2

- Status: Accepted
- Date: 2026-12-12
- Book references: [v2 engineering book](../book/v2/DataOrbit-v2-Engineering-Book.md) sections 2.7, 5.8; Appendix A entry 72

## Context

Data platforms often let users run Python, shell or JVM code inside pipelines. Running arbitrary code inside the backend process gives that code every permission of the platform: the database credentials, every workspace's files, and the host. v2 has no sandbox, permission model or plugin lifecycle for code.

## Decision

- v2 pipelines run **only native transformations and SQL on embedded DuckDB** (single `SELECT` statements, no file or network access). There is no node type for user code, no user-defined functions, and no loading of user JARs or scripts.
- In v3, user code runs **only through the plugin framework**, which brings explicit contracts, permissions and lifecycle management.

## Alternatives considered

- **Python nodes in a subprocess.** Rejected for v2: needs a sandbox, dependency management and resource limits that are not in v2 scope.
- **Groovy or JavaScript scripting in the JVM.** Rejected: runs with the backend's full permissions.

## Consequences

Some transformations need SQL or must wait for v3 plugins. The pipeline schema has no place to put code, so the rule is enforced by validation, not by convention.

## Verification

The schema rejects unknown node types (`invalid/01-python-node.yaml` in specification 06), and M4 tests prove DuckDB refuses file and network access.
