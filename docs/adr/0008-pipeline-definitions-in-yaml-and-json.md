# ADR-0008: Pipeline definitions in YAML and JSON with one schema

- Status: Accepted
- Date: 2026-12-12
- Book references: [v2 engineering book](../book/v2/DataOrbit-v2-Engineering-Book.md) sections 3.6, 5.7; Appendix A entry 68
- Specification: [06 Pipeline definition schema](../design/v2/06-pipeline-definition.md)

## Context

Pipelines must have one model for code authoring in v2 and the visual editor in v3 (book 3.6). The text format decides how readable definitions are in reviews and how strictly they can be validated.

## Decision

- Pipelines are written as code. **YAML is the default and documented format; JSON is accepted.**
- Both are parsed into the same JSON value and validated by **one JSON Schema** (2020-12), `docs/design/v2/pipeline/pipeline-definition.schema.json`. YAML is read with the YAML 1.2 core schema; duplicate keys, anchors, aliases, merge keys and custom tags are rejected.
- Definitions carry `schemaVersion`. Within a schema version changes are additive only; a breaking change needs a new schema version, and stored definitions of the old version keep running.
- The web application shows each pipeline as a read-only graph in v2; the v3 visual editor writes the same definitions.

## Alternatives considered

- **JSON only.** Strict and simple, but noisy to read and write by hand, and multi-line SQL is awkward.
- **YAML only.** Readable, but API clients and generated definitions naturally produce JSON; accepting both costs nothing because YAML 1.2 is a superset of JSON.
- **A custom DSL.** Rejected: its own parser, tooling and documentation for no gain over a schema-validated data format.

## Consequences

- One validator, one canonical stored form, two input syntaxes.
- YAML 1.1 parsers (which read `yes` and `no` as booleans) must not be used.

## Verification

The schema examples validate as documented in specification 06, section 3.1; M4 turns them into the validator's test fixtures.

## Amendment (M4, #113)

The parser and validator are snakeyaml-engine 3.2 (YAML 1.2 core schema; YAML 1.1 parsers are not used) and networknt json-schema-validator 3.0.9 (JSON Schema 2020-12 on Jackson 3), both in the `pipelines` module only. The validator's `jackson-dataformat-yaml` dependency is excluded: YAML is read only through snakeyaml-engine, with the checks of specification 06, section 6.

