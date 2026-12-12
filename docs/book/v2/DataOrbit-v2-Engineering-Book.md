# DataOrbit v2.0.0 — Engineering Book

**Project:** DataOrbit  
**Document:** Product and Engineering Specification  
**Version:** 2.0.0  
**Status:** Approved Planning Baseline  
**Revision:** 2, version scope split agreed  
**Date:** December 12, 2026  
**Repository:** https://github.com/rakshitsharma0402/DataOrbit

---

# Table of Contents

1. [Introduction](#1-introduction)
2. [Product Vision and Scope](#2-product-vision-and-scope)
3. [Platform Architecture](#3-platform-architecture)
4. [Domain and Module Design](#4-domain-and-module-design)
5. [Data Lifecycle and Platform Capabilities](#5-data-lifecycle-and-platform-capabilities)
6. [Security and Governance](#6-security-and-governance)
7. [Infrastructure and Deployment](#7-infrastructure-and-deployment)
8. [Quality, Reliability, and Performance](#8-quality-reliability-and-performance)
9. [Implementation Milestone Roadmap](#9-implementation-milestone-roadmap)
10. [Engineering and Release Standards](#10-engineering-and-release-standards)
11. [Appendix A — Approved Decision Register](#appendix-a--approved-decision-register)
12. [Appendix B — Glossary](#appendix-b--glossary)
13. [Appendix C — Document Governance](#appendix-c--document-governance)

---

# 1. Introduction

## 1.1 Purpose

This book defines the product vision, architecture, engineering direction, technical specifications, and implementation roadmap for DataOrbit v2.

It serves as the central engineering reference for developing the second major version of DataOrbit.

The document translates the approved v2 product decisions into a technical blueprint. It establishes what DataOrbit v2 aims to become, how its architecture should evolve, and how its capabilities should be delivered through incremental milestones.

This document describes the approved design direction. It does not claim that planned capabilities have already been implemented.

## 1.2 Project Background

DataOrbit began as a data management application focused on reliable CSV ingestion, validation, classification, storage, and lifecycle tracking.

Version 1 established the technical foundation:

- A modular backend.
- A web-based user interface.
- CSV ingestion and validation.
- Deterministic storage classification.
- Tiered local filesystem storage.
- PostgreSQL-backed operational state.
- Checksums and integrity verification.
- Processing workflows and recovery mechanisms.
- Dataset history and status tracking.

Version 2 builds upon this foundation and expands the project into a complete data platform.

## 1.3 Version Evolution

DataOrbit has a deliberately limited major-version journey.

| Version | Purpose | Direction |
|---|---|---|
| v1 | Foundation | Establish reliable data management |
| v2 | Platform | Build the core data lifecycle platform |
| v3 | Completion | Open the platform to external systems and developers, then finish it |

v3 is the final planned major version. There is no planned v4 or indefinite major-version expansion.

Maintenance, bug fixes, dependency updates, and security improvements may continue after v3.

Section 2.9 defines which capabilities belong to v2 and which to v3.

## 1.4 Intended Audience

This book is intended for:

- Developers contributing to DataOrbit.
- Engineers studying the platform architecture.
- Developers evaluating or extending the platform.

It assumes general software engineering familiarity while explaining important concepts without sacrificing technical depth.

## 1.5 Document Scope

This book covers:

- Product vision and requirements.
- Platform architecture.
- Domain boundaries and module responsibilities.
- Dataset identity and catalog.
- Data ingestion and formats.
- Schema management and data quality.
- Pipelines and transformations.
- Execution and job management.
- Storage and persistence.
- Lineage and data delivery.
- Workspaces and governance.
- Security.
- Observability and analytics.
- Deployment and infrastructure.
- Developer experience and extensibility.
- Quality and reliability.
- Migration from v1.
- Implementation milestones.
- Release standards.

---

# 2. Product Vision and Scope

## 2.1 Vision

DataOrbit aims to provide a complete, open-source environment for the entire data lifecycle.

The platform should allow users to ingest, organize, store, validate, transform, process, discover, govern, monitor, and deliver data through one coherent environment.

The objective is not to build a collection of unrelated data utilities.

The objective is to create a unified platform in which individual capabilities work together through common data models, services, interfaces, and execution mechanisms.

## 2.2 Product Positioning

DataOrbit v2 is both a framework and a platform.

As a platform, it provides ready-to-use capabilities through a unified application.

As a framework, it provides stable contracts and extension points that allow additional connectors, storage providers, processing engines, and integrations.

These two directions should reinforce one another rather than create separate products.

## 2.3 Target Audience

DataOrbit is intended to be general-purpose.

Potential users include:

- Individual developers.
- Data engineers.
- Data analysts.
- Small engineering teams.
- Organizations requiring a self-hosted data environment.
- Developers building data integrations and workflows.

The platform should remain approachable to general users without sacrificing the depth required by advanced engineering workflows.

## 2.4 Core Product Principles

### Unified experience

Data assets, pipelines, jobs, quality results, lineage, and operational information should belong to one coherent environment.

### Incremental evolution

Existing v1 capabilities should be extended where practical.

### Explicit architecture

Domains should have clear responsibilities and controlled dependencies.

### Extensibility

Additional capabilities should be introduced through stable contracts.

### Reliability

Data integrity, durable execution, recoverability, and predictable behavior are foundational requirements.

### Practical engineering

Complexity should be introduced only when it solves a real problem.

### Open-source development

The platform should remain openly developed, documented, and accessible.

## 2.5 Complete Data Lifecycle

DataOrbit v2 should support the following lifecycle:

1. Data source identification.
2. Data ingestion.
3. Format detection and interpretation.
4. Schema validation.
5. Data quality evaluation.
6. Dataset registration.
7. Storage and organization.
8. Metadata management.
9. Transformation and processing.
10. Pipeline execution.
11. Lineage tracking.
12. Governance and access control.
13. Monitoring and operational analytics.
14. Data export and delivery.

The lifecycle is interconnected. For example, a transformation should produce a registered output asset, create lineage relationships, record execution information, and expose quality results.

## 2.6 Product Capability Scope

The capability scope is split between v2 and v3. v2 builds the core platform; v3 adds external integrations, the developer ecosystem and the remaining depth.

| Domain | v2 | v3 |
|---|---|---|
| Data catalog | Asset registration, versions, metadata, tags, owners, metadata search | Full-text search, relationship browsing |
| Ingestion | File uploads, connector contract | Database, REST API and S3-compatible connectors, incremental loads, resumable uploads |
| Formats | CSV (including delimiter and comment-line dialects), JSON, JSONL, Parquet | Additional formats only through plugins |
| Schema | Detection, registration, validation, versioning, change detection between versions | Compatibility rules and evolution policies |
| Quality | Reusable rules, quality reports, basic profiling | Quality trends, anomaly detection, alerts |
| Pipelines | Code-defined pipelines (YAML by default, JSON accepted), read-only graph view | Visual pipeline editor over the same model |
| Processing | Native transformations, SQL on embedded DuckDB | Spark adapter, streaming ingestion as micro-batches |
| Execution | Durable jobs, embedded executor, schedules, retries, timeouts, cancellation | Separate workers when justified by evidence |
| Storage | PostgreSQL metadata, local filesystem object storage, storage tiers per version | S3-compatible storage provider |
| Lineage | Dataset and pipeline-level lineage, run provenance | Column-level lineage, impact analysis |
| Governance | Ownership, audit log, deletion with a retention window | Classification, retention policies, sensitive-data masking |
| Security | Local accounts, sessions, workspace roles, TLS through a reverse proxy | OpenID Connect single sign-on |
| Observability | Structured logs, metrics endpoint, health, execution history, overview page | Dashboards, tracing, analytics, in-app notifications |
| Interfaces | Web application, REST API (`/api/v2`) with OpenAPI documentation | Stable versioned API, SDK, CLI |
| Extensions | Connector and format contracts with built-in implementations | Plugin framework for connectors and transformations |
| Deployment | Docker Compose package with a TLS reverse proxy | Hardened Docker Compose package, online backup |

## 2.7 Out of Scope

The following are not mandatory initial v2 objectives unless later implementation evidence justifies them:

- Replacing every specialized data-processing platform.
- Building a proprietary distributed processing engine.
- Implementing every possible data connector.
- Supporting every data format.
- Building a general-purpose cloud infrastructure provider.
- Providing every advanced enterprise governance capability immediately.
- Introducing microservices solely to increase architectural complexity.
- Building an unlimited plugin marketplace.
- Supporting every programming language with a full SDK.
- Kubernetes or Helm deployment. Docker Compose is the deployment method in every version.
- Running arbitrary user-written code in v2 pipelines. In v3, user code runs only through the plugin framework.
- Apache Flink and formats such as Avro, ORC and XML, unless a plugin adds them.
- Email and external messaging notification channels.

These exclusions do not prevent future extension through the approved architecture.

## 2.8 Definition of Platform Completeness

DataOrbit v2 should be considered complete when its core lifecycle capabilities operate as an integrated system.

A feature existing independently is not sufficient.

For example, a pipeline implementation should integrate with assets, execution, storage, lineage, quality, observability, and access control.

The v2 release should represent a usable platform rather than a collection of partially connected modules.

## 2.9 Version Scope

### v2: core platform

v2 turns the v1 foundation into a core data platform that runs as one backend on a single machine or server and upgrades a v1 installation in place.

v2 is complete when a workspace user can ingest a CSV, JSON or Parquet file, see its quality report, run a scheduled SQL pipeline on it, and follow the output back to its source in the lineage graph, after a v1 database and storage root have been migrated.

### v3: ecosystem and completion

v3 opens the platform to external systems and developers, then freezes its public contracts into a finished product. After `v3.0.0`, only maintenance follows.

v3 is complete when a team can deploy DataOrbit with Docker Compose, sign in through single sign-on, ingest from a database, build a pipeline visually, run it on Spark, inspect column-level lineage and quality trends, and automate the same work through the SDK or CLI.

### Closing v1 limitations

The v1 known limitations (`docs/known-limitations.md`) are resolved in v2 as follows:

| v1 limitation | v2 resolution |
|---|---|
| L1 No authentication | Local accounts, sessions and workspace roles (M1) |
| L3 Local storage only | Storage provider contract kept; S3-compatible provider in v3 |
| L6 Strict comma-only CSV | CSV dialects: `;`, `\|` and tab delimiters, leading `#` comment lines (M2) |
| L8 No progress percentage | Live progress with a percentage over WebSocket (M3) |
| L9 Backup needs the backend stopped | Backup scripts extended to v2 data in v2; online backup in v3 |
| L10, L11 No resolution actions | Confirmed review actions for stuck uploads, jobs and tasks (M3) |
| L13 Generic error for changed objects | Specific error code (M6) |
| L14, L15 Tomcat pin, Dependabot off | Dependency upkeep (M6) |

v1 also allowed no deletion of stored datasets. v2 adds deletion with a retention window and verified removal (M2).

---

# 3. Platform Architecture

## 3.1 Architectural Direction

DataOrbit v2 will evolve from the v1 modular application into a domain-oriented modular monolith.

The architecture should preserve the ability to separate selected workloads or services later, but physical service separation is not an initial requirement.

The modular monolith provides:

- Lower operational complexity.
- Simpler local development.
- Straightforward debugging.
- Direct in-process communication.
- Strong module boundaries.
- Easier integration testing.
- A controlled path toward future distribution.

## 3.2 Architectural Principles

1. Domain-oriented boundaries.
2. Explicit contracts between modules.
3. Clear ownership of data and business rules.
4. Separation of application, domain, and infrastructure responsibilities.
5. Direct calls for immediate operations.
6. Events for asynchronous communication.
7. Durable execution state.
8. Independent dataset and metadata storage.
9. Extensible integration contracts.
10. Deployment flexibility.

## 3.3 Logical Architecture

The following diagram represents logical responsibilities, not a mandatory physical deployment layout.

```mermaid
flowchart TB
    subgraph Interfaces
        WEB[Web Application]
        API[REST API]
        SDK[SDK]
        CLI[CLI]
    end

    subgraph Platform["DataOrbit Platform"]
        ID[Identity and Workspaces]
        CAT[Catalog and Assets]
        ING[Ingestion]
        FMT[Formats and Schemas]
        QUAL[Data Quality]
        PIPE[Pipelines]
        EXEC[Execution and Jobs]
        STOR[Storage]
        LIN[Lineage]
        GOV[Governance]
        OBS[Observability]
        EXT[Connectors and Extensions]
    end

    subgraph Persistence
        DB[(PostgreSQL)]
        OBJ[(Object and File Storage)]
        MET[Analytics Storage]
    end

    WEB --> API
    SDK --> API
    CLI --> API

    API --> ID
    API --> CAT
    API --> ING
    API --> PIPE

    ING --> FMT
    ING --> QUAL
    ING --> STOR
    ING --> CAT

    PIPE --> EXEC
    EXEC --> CAT
    EXEC --> STOR
    EXEC --> QUAL
    EXEC --> LIN

    GOV --> ID
    GOV --> CAT

    ID --> DB
    CAT --> DB
    PIPE --> DB
    EXEC --> DB
    LIN --> DB
    OBS --> DB

    STOR --> OBJ
    OBS --> MET
    EXT --> ING
    EXT --> STOR
    EXT --> EXEC
```

## 3.4 Domain-Oriented Modular Architecture

Each major business capability should have an identifiable domain boundary.

A domain owns its business rules and exposes contracts to other domains.

A domain should not directly manipulate another domain's internal persistence structures.

A conceptual internal structure is:

```text
domain-name/
├── api/
│   ├── contract/
│   └── service/
├── application/
│   ├── command/
│   ├── query/
│   └── handler/
├── domain/
│   ├── model/
│   ├── service/
│   └── event/
└── infrastructure/
    ├── persistence/
    ├── adapter/
    └── configuration/
```

The exact physical package and module arrangement should be finalized during M0 and implementation.

Not every domain needs every directory.

## 3.5 Hybrid Execution Architecture

The initial system should support embedded execution.

Execution interfaces should remain independent of the specific runtime implementation.

This makes it possible to introduce separate workers later without redesigning pipeline definitions and job contracts.

Conceptually:

```mermaid
flowchart LR
    API[Execution API]
    JOB[Job Manager]
    ROUTER[Execution Dispatcher]
    EMBED[Embedded Executor]
    WORKER[Future Worker Executor]
    ENGINE[Processing Engine]

    API --> JOB
    JOB --> ROUTER
    ROUTER --> EMBED
    ROUTER --> WORKER
    EMBED --> ENGINE
    WORKER --> ENGINE
```

A future worker implementation is an architectural extension, not an assumption that distributed workers must exist in the first milestone.

## 3.6 Pipeline Definition Architecture

Visual and code-based pipeline authoring must use the same underlying pipeline model.

The visual editor should not introduce a separate execution format.

```mermaid
flowchart TB
    VIS[Visual Pipeline Editor]
    CODE[Code Pipeline Editor]
    MODEL[Unified Pipeline Definition]
    VALID[Pipeline Validation]
    PLAN[Execution Planning]
    RUN[Execution Runtime]

    VIS --> MODEL
    CODE --> MODEL
    MODEL --> VALID
    VALID --> PLAN
    PLAN --> RUN
```

This ensures that pipelines can be authored, validated, stored, versioned, and executed consistently regardless of the authoring interface.

In v2, pipelines are authored as code. YAML is the default and documented format, and JSON is accepted as well; both are validated against one schema, since YAML 1.2 is a superset of JSON. The web application shows each pipeline as a read-only graph. The visual editor arrives in v3 and edits the same definition.

## 3.7 Communication Model

DataOrbit uses a hybrid communication strategy.

### Direct communication

Direct calls are suitable for operations requiring immediate results.

Examples:

- Loading an asset.
- Validating a request.
- Retrieving pipeline metadata.
- Checking access permissions.

### Event-driven communication

Events are suitable for notifying other domains about completed or significant operations.

Examples:

- Dataset registered.
- Ingestion completed.
- Pipeline execution started.
- Pipeline execution completed.
- Quality evaluation failed.
- Asset version created.

### Event reliability

Events should initially use in-process mechanisms where appropriate.

Operations requiring durable delivery should introduce transactional persistence, such as an outbox pattern.

An external message broker should be introduced only when the workload and deployment requirements justify it.

## 3.8 API Architecture

REST is the primary external API style.

The API should be:

- Versioned.
- Consistent.
- Documented with OpenAPI.
- Based on stable resource contracts.
- Compatible with SDK and CLI consumption.
- Protected by centralized authorization.

GraphQL or gRPC may be considered when a concrete use case justifies their introduction.

v2 endpoints live under `/api/v2`. The v1 endpoints under `/api/v1` are retired once the v1 migration is verified; both versions are not maintained side by side.

## 3.9 Persistence Architecture

DataOrbit should separate operational metadata from actual datasets and processing artifacts.

```mermaid
flowchart TB
    APP[DataOrbit Application]

    APP --> META[Metadata and Operational State]
    APP --> DATA[Dataset and Artifact Storage]
    APP --> ANALYTICS[Analytics Storage]

    META --> PG[(PostgreSQL)]
    DATA --> OBJ[(Object or File Storage)]
    ANALYTICS --> OLAP[(Specialized Analytics Store)]
```

PostgreSQL is the initial relational database.

Object or file storage holds datasets and large artifacts.

A specialized analytics store may be introduced when operational database workloads are no longer appropriate for analytical queries.

## 3.10 Database Ownership

Each domain should own its persistence responsibilities.

Cross-domain queries should use explicit query services, projections, or well-defined contracts.

Direct access to another domain's internal tables should not become the default integration strategy.

## 3.11 API and Interface Consistency

All supported interfaces should use common platform services.

The web application, SDK, and CLI should not implement their own independent business logic.

The REST API acts as the shared external interface.

## 3.12 Real-Time Communication

WebSocket or equivalent event-driven communication should support real-time updates from the beginning of the platform implementation.

Examples include:

- Ingestion progress.
- Pipeline execution status.
- Job state changes.
- Quality evaluation results.
- Operational dashboard updates.

The REST API remains the authoritative source of persisted state.

Real-time events are notifications and should not be treated as the only record of an operation.

---

# 4. Domain and Module Design

## 4.1 Overview

The platform should be divided into business-oriented domains with explicit contracts.

The following domains form the proposed v2 logical architecture.

## 4.2 Identity and Tenancy

Responsibilities:

- Authentication.
- User identity.
- Workspaces.
- Membership.
- Tenant context.
- Authorization integration.
- Identity provider integration.

The architecture should support multiple users and tenant isolation from the beginning.

A default workspace can be used initially.

Multiple workspaces, membership, and fine-grained permissions can be introduced progressively.

## 4.3 Catalog and Asset Management

The catalog is the central registry of data assets.

It should provide:

- Asset registration.
- Stable asset identity.
- Asset metadata.
- Version information.
- Tags and classifications.
- Ownership information.
- Search and discovery.
- Relationships between assets.

The asset model should not be limited to CSV files.

It should be extensible to datasets, files, tables, streams, and other supported data resources.

### Asset identity

Asset identity must be independent of the physical location or content version.

Conceptually:

```text
Asset
├── Asset ID
├── Workspace ID
├── Name
├── Type
├── Description
├── Owner
├── Classification
└── Versions
    ├── Version ID
    ├── Schema Reference
    ├── Storage Reference
    ├── Checksum
    └── Creation Metadata
```

A new version should not create a completely unrelated asset unless the business semantics require a new identity.

## 4.4 Ingestion Domain

Responsibilities:

- Upload initialization.
- Source registration.
- Ingestion requests.
- Connector execution.
- Staging.
- Format detection.
- Validation coordination.
- Dataset registration.
- Ingestion status.

The initial ingestion experience should prioritize file uploads.

Database, API, and object-storage ingestion should be added through connectors.

Incremental ingestion, CDC, and streaming can be introduced later.

## 4.5 Format and Schema Domain

The format framework should support:

- Format detection.
- Format-specific readers.
- Schema extraction.
- Schema registration.
- Schema validation.
- Schema versioning.
- Compatibility checks.

Initial formats:

- CSV.
- JSON.
- JSONL.
- Parquet.

Future candidates include:

- Avro.
- ORC.
- XML.

Format support should be introduced through explicit contracts rather than format-specific logic scattered across the application.

## 4.6 Data Quality Domain

The quality framework should provide reusable validation and evaluation capabilities.

Initial responsibilities:

- Rule definitions.
- Rule execution.
- Validation results.
- Quality reports.
- Reusable checks.
- Quality history.

Progressive capabilities:

- Data profiling.
- Quality metrics.
- Anomaly detection.
- Alerting.
- Quality trends.

Quality results should be associated with relevant assets and versions.

## 4.7 Pipeline Domain

The pipeline domain defines how data operations are organized into executable workflows.

Responsibilities:

- Pipeline definitions.
- Pipeline versions.
- Node definitions.
- Dependency relationships.
- Validation.
- Execution planning.
- Visual and code authoring contracts.

A pipeline should describe the workflow independently of its runtime implementation.

## 4.8 Execution and Job Management

Responsibilities:

- Job creation.
- Scheduling.
- Execution dispatch.
- Runtime coordination.
- State transitions.
- Retry policies.
- Timeout enforcement.
- Cancellation.
- Recovery.
- Execution history.

The initial implementation should use embedded execution with durable job management.

The architecture should preserve future worker separation.

## 4.9 Storage Domain

Storage responsibilities include:

- Dataset persistence.
- Artifact persistence.
- Storage provider contracts.
- Object lifecycle.
- Retrieval.
- Integrity verification.
- Storage metadata.
- Reconciliation.

PostgreSQL stores metadata and operational state.

Object or file storage stores actual datasets and artifacts.

Specialized storage providers may be introduced through common interfaces.

## 4.10 Lineage and Provenance

Lineage records relationships between data assets and operations.

Initial lineage should capture:

- Source assets.
- Pipeline inputs.
- Pipeline outputs.
- Dataset versions.
- Execution relationships.
- Creation and transformation history.

Progressive lineage capabilities:

- Column-level lineage.
- Transformation-level lineage.
- Impact analysis.
- Dependency visualization.

## 4.11 Governance Domain

Responsibilities:

- Ownership.
- Data classification.
- Metadata policies.
- Retention.
- Audit records.
- Governance rules.
- Policy enforcement integration.

Governance should be integrated with asset registration, ingestion, storage, and access control.

## 4.12 Observability and Analytics

Responsibilities:

- Structured logs.
- Application metrics.
- Health information.
- Execution history.
- Operational dashboards.
- Resource monitoring.
- Performance measurements.

Progressive capabilities include:

- Distributed tracing.
- Alerts.
- Advanced analytics.
- Custom dashboards.
- Operational trend analysis.

## 4.13 Connector and Extension Domain

Connectors and plugins extend platform capabilities.

Initial architecture should establish:

- Stable extension contracts.
- Built-in connector registration.
- Versioned interfaces.
- Configuration contracts.
- Capability discovery.

Advanced plugin discovery, permissions, lifecycle management, and distribution can be added progressively.

## 4.14 Domain Responsibility Matrix

| Domain | Primary ownership |
|---|---|
| Identity | Users, identity, workspace membership |
| Catalog | Asset identity and metadata |
| Ingestion | Data acquisition workflows |
| Formats | Format interpretation and schemas |
| Quality | Quality rules and results |
| Pipelines | Workflow definitions |
| Execution | Jobs and runtime coordination |
| Storage | Dataset and artifact persistence |
| Lineage | Data dependency relationships |
| Governance | Policies, ownership, audit |
| Observability | Operational telemetry |
| Extensions | Connectors and plugins |

---

# 5. Data Lifecycle and Platform Capabilities

## 5.1 Lifecycle Integration

The central engineering objective of v2 is the integration of the complete data lifecycle.

A typical lifecycle should work as follows:

```mermaid
flowchart TD
    SOURCE[Data Source]
    INGEST[Ingestion]
    FORMAT[Format Detection]
    SCHEMA[Schema Validation]
    QUALITY[Quality Evaluation]
    REGISTER[Asset Registration]
    STORE[Storage]
    PIPE[Pipeline Processing]
    LINEAGE[Lineage Recording]
    DELIVERY[Data Delivery]
    MONITOR[Monitoring and Governance]

    SOURCE --> INGEST
    INGEST --> FORMAT
    FORMAT --> SCHEMA
    SCHEMA --> QUALITY
    QUALITY --> REGISTER
    REGISTER --> STORE
    STORE --> PIPE
    PIPE --> LINEAGE
    LINEAGE --> DELIVERY
    REGISTER --> MONITOR
    PIPE --> MONITOR
    DELIVERY --> MONITOR
```

This represents a logical workflow. Actual operations may be asynchronous, conditional, or repeated.

## 5.2 Data Ingestion

Ingestion should be unified across different source types.

Initial support:

- File uploads.

Extensible source categories:

- Relational databases.
- REST APIs.
- Object storage.
- External data platforms.
- Streaming sources.

An ingestion request should capture:

- Source information.
- Workspace context.
- Target asset information.
- Format configuration.
- Validation requirements.
- Storage destination.
- Execution configuration.
- Request metadata.

Ingestion operations should be traceable and recoverable.

## 5.3 Upload and Staging

The initial ingestion architecture should preserve the separation between upload and final dataset registration.

Staging allows the system to validate and inspect incoming data before committing it to its final storage location.

A successful workflow should avoid registering incomplete or invalid datasets as usable assets.

Resumable uploads are planned for v3.

## 5.4 Data Format Framework

The format framework should separate generic ingestion orchestration from format-specific reading and interpretation.

Conceptual interface:

```java
public interface DataFormatProvider {

    String formatId();

    boolean supports(SourceDescriptor source);

    SchemaDescriptor detectSchema(SourceDescriptor source);

    ValidationResult validate(
        SourceDescriptor source,
        ValidationOptions options
    );

    DataReader createReader(SourceDescriptor source);
}
```

This is illustrative pseudocode, not a finalized implementation contract.

Each format provider should be independently testable.

The CSV provider keeps the strict v1 interpretation and adds declared dialects: comma, semicolon, pipe and tab delimiters, leading `#` comment lines, and an optional UTF-8 byte order mark. The dialect is declared at upload, suggested by detection, and recorded with the asset version. A file that does not match its declared dialect is still quarantined.

## 5.5 Schema Management

Schema management should include:

- Schema detection.
- Schema registration.
- Schema versioning.
- Schema-to-dataset association.
- Schema validation.
- Compatibility evaluation.

Schema changes should be visible and controlled.

The platform should distinguish between schema evolution and accidental data corruption.

## 5.6 Data Quality Framework

The quality framework should support reusable checks.

Example categories:

| Category | Example |
|---|---|
| Completeness | Required values are present |
| Validity | Values match expected formats |
| Uniqueness | Keys do not contain duplicates |
| Consistency | Related values agree |
| Accuracy | Values meet defined business rules |
| Freshness | Data meets freshness expectations |
| Volume | Record counts meet expectations |

Quality checks should produce structured results.

A quality result should identify:

- Evaluated asset.
- Evaluated version.
- Rules executed.
- Execution timestamp.
- Success or failure.
- Metrics.
- Failure details.

## 5.7 Pipeline Model

A pipeline consists of executable steps connected through dependencies.

Each pipeline should have:

- Stable identity.
- Version.
- Definition.
- Input references.
- Output definitions.
- Configuration.
- Validation state.
- Execution history.

Pipeline nodes may represent:

- Ingestion.
- Validation.
- Transformation.
- SQL execution.
- Data quality checks.
- Export.
- External engine operations.

Visual and code-based authoring should generate the same underlying representation.

In v2 this representation is written as YAML or JSON (section 3.6).

## 5.8 Transformation Architecture

DataOrbit uses a hybrid transformation model: native lightweight transformations, SQL, and adapters for external processing engines.

| Mechanism | Version |
|---|---|
| Native transformations | v2 |
| SQL on embedded DuckDB | v2 |
| External Spark adapter | v3 |
| User-written code through plugins | v3 |

DuckDB runs embedded in the backend process for pipeline SQL and for Parquet and large-file work. PostgreSQL remains the metadata and operational store; it does not run pipeline SQL.

External engines are integrations, not mandatory dependencies of the platform. Apache Flink is not planned.

The platform should not attempt to reproduce every capability of specialized processing engines.

## 5.9 Batch and Streaming

Batch processing is the initial priority.

Architecture contracts should preserve future streaming support without forcing streaming semantics into batch execution. v3 adds streaming ingestion, for example from Kafka, processed as micro-batches.

Batch and streaming may share concepts such as:

- Assets.
- Schemas.
- Pipelines.
- Execution metadata.
- Lineage.

However, they must retain appropriate differences in execution semantics, delivery guarantees, and state management.

## 5.10 Execution and Scheduling

The job system should provide:

- Durable job records.
- State transitions.
- Scheduling.
- Retries.
- Timeouts.
- Cancellation.
- Execution history.
- Recovery.

A conceptual state model:

```mermaid
stateDiagram-v2
    [*] --> CREATED
    CREATED --> QUEUED
    QUEUED --> RUNNING
    RUNNING --> SUCCEEDED
    RUNNING --> FAILED
    RUNNING --> CANCELLED
    FAILED --> RETRY_PENDING
    RETRY_PENDING --> QUEUED
    SUCCEEDED --> [*]
    CANCELLED --> [*]
```

The final state model must define all allowed transitions, terminal states, retry behavior, and recovery semantics.

Jobs should not rely solely on in-memory state.

## 5.11 Scheduling

The initial implementation should use an embedded scheduler with durable job management.

Scheduling should support:

- One-time jobs.
- Recurring schedules.
- Execution limits.
- Timeouts.
- Retry policies.
- Workspace context.

A future distributed scheduler or worker pool may be introduced when justified.

## 5.12 Dataset Versioning

A dataset should have stable identity and independently identifiable versions.

Each version should reference:

- Schema.
- Storage location.
- Checksum or integrity metadata.
- Creation time.
- Source operation.
- Relevant lineage information.

The platform should preserve historical version references where retention policies permit.

Each version keeps the storage tier (HOT, WARM or COLD) assigned by the v1 classification policy, together with the policy revision used.

An asset or version can be deleted. Deletion first marks it deleted and hides it, keeps the bytes for a retention window (7 days by default, as for v1 quarantine), then removes them with verified evidence and an audit record. Deletion is refused while a pipeline or a newer lineage relationship depends on the version, unless the dependency is resolved first.

## 5.13 Data Discovery

Initial discovery capabilities:

- Search by name.
- Search by metadata.
- Filtering.
- Tags.
- Asset types.
- Workspace browsing.
- Ownership.

Progressive capabilities:

- Full-text search.
- Semantic search.
- Recommendations.
- Advanced discovery analytics.

## 5.14 Data Lineage

Initial lineage should represent dataset-level relationships and pipeline input/output dependencies.

Example:

```mermaid
flowchart LR
    A[Source Dataset]
    B[Ingestion Pipeline]
    C[Validated Dataset]
    D[Transformation Pipeline]
    E[Output Dataset]

    A --> B
    B --> C
    C --> D
    D --> E
```

Lineage should be generated from recorded operations rather than inferred from asset names.

## 5.15 Data Export and Delivery

The initial delivery capability should support file export and download.

The architecture should allow future destination adapters for:

- Databases.
- APIs.
- Object storage.
- External data platforms.

Delivery operations should record destination, status, execution history, and relevant integrity information.

## 5.16 Unified Dashboard

The dashboard should provide an operational overview.

Initial information:

- Registered assets.
- Recent ingestion operations.
- Pipeline execution status.
- Recent failures.
- Quality results.
- Storage usage.
- Operational health.

v2 provides this as an overview page. Advanced analytics and customizable dashboards are part of v3.

## 5.17 Reporting and Analytics

Reporting should provide visibility into:

- Pipeline performance.
- Job success rates.
- Ingestion activity.
- Dataset growth.
- Storage utilization.
- Data quality trends.
- System resource utilization.

Operational analytics should avoid creating uncontrolled reporting workloads against transactional tables.

A dedicated analytics storage strategy may be introduced when justified. Reporting and analytics are planned for v3.

## 5.18 Notifications

In-app notifications are the only planned notification channel and arrive in v3.

They should communicate significant events such as:

- Pipeline failure.
- Ingestion completion.
- Quality failure.
- Job completion.
- Governance events.

Email, external messaging, and other channels are out of scope.

---

# 6. Security and Governance

## 6.1 Security Philosophy

Security should be designed into the architecture rather than introduced as a final release task.

DataOrbit should establish identity, authorization, isolation, secret management, and audit foundations early.

Security capabilities can be introduced progressively, but domain boundaries must not assume a permanently single-user environment.

## 6.2 Authentication

The platform should support a clear authentication boundary.

Potential capabilities:

- User authentication.
- Session management.
- Token-based API access.
- Identity provider integration.
- Credential lifecycle management.

v2 provides local accounts with a modern adaptive password hash, server-side sessions, CSRF protection and login rate limiting (M1). v3 adds OpenID Connect single sign-on.

Authentication should not be implemented independently by individual domains.

## 6.3 Authorization

Authorization should support role-based access control.

Initial conceptual roles may include:

- Platform administrator.
- Workspace administrator.
- Workspace member.
- Read-only user.

The exact permissions should be defined by resource and operation.

A role name alone should not substitute for explicit permission checks.

## 6.4 Workspace Isolation

Workspace-aware architecture should exist from the beginning.

Each relevant resource should have an explicit workspace or tenant ownership context.

Authorization checks should ensure that users cannot access resources outside their permitted scope.

The initial implementation may use logical isolation.

Future infrastructure may support dedicated databases, storage, or compute resources for stronger isolation.

## 6.5 Sensitive Data Protection

Security controls should include:

- Secure secret storage.
- Encryption in transit.
- Appropriate encryption at rest.
- Access enforcement.
- Sensitive-data classification.
- Audit records.
- Secure configuration.
- Protection against accidental credential exposure.

Automated sensitive-data discovery and masking are planned for v3.

## 6.6 Secret Management

Secrets should not be stored as ordinary application configuration.

The platform should provide a secret-management abstraction that can integrate with deployment-specific secret providers.

Examples include:

- Database credentials.
- API tokens.
- Connector credentials.
- External engine credentials.
- Object-storage credentials.

Secrets should not appear in logs, exception messages, or API responses.

## 6.7 Governance Policies

The governance foundation should support:

- Data ownership.
- Data classification.
- Retention policies.
- Metadata policies.
- Audit history.
- Access-policy integration.

Policy enforcement should be consistent across ingestion, catalog, storage, pipelines, and delivery.

## 6.8 Retention

Retention policies should define how long relevant records and artifacts are retained.

Different retention categories may include:

- Dataset versions.
- Temporary staging files.
- Failed ingestion artifacts.
- Execution logs.
- Audit records.
- Notifications.

Deletion should account for references, dependencies, legal or operational retention requirements, and recovery expectations.

## 6.9 Auditability

Important user and system actions should be auditable.

Examples:

- Authentication events.
- Permission changes.
- Workspace membership changes.
- Dataset deletion.
- Policy modification.
- Pipeline changes.
- Export operations.
- Administrative operations.

Audit records should be protected from unauthorized modification.

## 6.10 Multi-Tenancy Strategy

The platform should be flexible enough to support different isolation levels.

Initial direction:

- Logical workspace isolation.

Future options:

- Dedicated database.
- Dedicated storage.
- Dedicated execution resources.
- Dedicated infrastructure.

The platform should avoid assuming that every tenant shares all resources permanently.

## 6.11 Transport Security

v1 was safe only because it bound a loopback address for one trusted user. With accounts and workspaces, v2 can be reached by other people, so the Docker Compose package places a reverse proxy with TLS in front of the application. The backend listens only on the internal container network. Running without TLS is supported only on loopback for development.

---

# 7. Infrastructure and Deployment

## 7.1 Deployment Direction

DataOrbit is self-hosted and deployed with Docker Compose in every version. Kubernetes and Helm are not part of the plan.

A single-host Compose deployment matches the modular monolith with embedded execution, keeps operations simple, and remains practical to maintain.

Contributors can also run the backend and frontend directly, as in v1.

## 7.2 Deployment Architecture

A conceptual deployment:

```mermaid
flowchart TB
    USER[Users and Clients]
    PROXY[Reverse Proxy with TLS]
    WEB[Web Application]
    API[DataOrbit API with Embedded Execution and DuckDB]
    PG[(PostgreSQL)]
    OBJ[(Object or File Storage)]

    USER --> PROXY
    PROXY --> WEB
    PROXY --> API

    API --> PG
    API --> OBJ
```

## 7.3 Docker Compose Package

The Compose package should provide:

- Application and web images.
- PostgreSQL with a persistent volume.
- A storage volume for datasets and artifacts.
- A reverse proxy with TLS.
- Health checks.
- Documented environment configuration.
- Secrets supplied through files or environment, never committed as plaintext.
- Graceful shutdown and restart behavior.
- Upgrade and rollback instructions.

v3 hardens the package and adds online backup.

## 7.4 Container Images

Application images are built in CI and published to GitHub Packages with each release.

Images should be versioned with the release tag, run as a non-root user, and contain no secrets.

## 7.5 Local Development

Local development should remain practical.

Developers should be able to start the required services with a documented local workflow.

Potential components:

- Backend application.
- Frontend application.
- PostgreSQL.
- Local filesystem or development object storage.
- Test infrastructure.

The local environment should resemble production behavior where practical without reproducing the entire production infrastructure.

## 7.6 Configuration Architecture

Configuration should combine centralized loading with domain-owned schemas.

The platform should support:

- Environment variables.
- Configuration profiles.
- Validated defaults.
- Secret integration.
- Domain-specific validation.
- Controlled runtime changes.

Runtime configuration changes should be auditable where they affect operational behavior.

## 7.7 Storage Providers

Storage contracts should be independent of the storage provider.

Potential implementations:

- Local filesystem.
- S3-compatible object storage.
- Other supported object-storage providers.

The initial implementation should preserve a clear separation between logical storage references and physical storage locations. v2 uses the local filesystem provider; the S3-compatible provider arrives in v3.

## 7.8 Database Strategy

PostgreSQL is the initial relational database.

Database responsibilities include:

- Identity metadata.
- Workspace information.
- Asset metadata.
- Pipeline definitions.
- Job records.
- Execution state.
- Lineage.
- Governance metadata.
- Operational records.

Database schema evolution should be versioned and tested.

Flyway or an equivalent migration mechanism should be retained consistently with the established v1 foundation unless a documented technical reason requires a change.

## 7.9 Backup and Disaster Recovery

The initial v2 direction includes:

- Automated backup foundations.
- Backup retention.
- Integrity verification.
- Documented restore procedures.
- Tested restoration workflows.

Advanced capabilities may include:

- Point-in-time recovery.
- Replication.
- Automated failover.
- Cross-region recovery.

A backup process is not considered reliable merely because a backup file exists.

Restoration must be tested.

v2 extends the v1 backup, restore and verification scripts to cover the v2 database schema, storage volume and DuckDB files; backup still requires a short stop. v3 adds online backup without downtime.

## 7.10 Resource Management

The platform should establish:

- Concurrency limits.
- Timeouts.
- Resource limits.
- Execution quotas foundations.
- Controlled scheduling.

Progressive capabilities include:

- Dynamic allocation.
- Advanced quotas.
- Autoscaling.
- Resource-aware scheduling.

## 7.11 Observability

Observability should be designed into the deployment architecture.

Initial foundations:

- Structured logs.
- Application metrics.
- Health endpoints.
- Job execution history.
- Resource measurements.

Progressive capabilities:

- Distributed tracing.
- Alerts.
- Dashboards.
- Operational analytics.

## 7.12 Real-Time Updates

WebSocket or equivalent event-driven communication should be supported from the beginning.

The platform should define:

- Event contracts.
- Connection lifecycle.
- Authorization.
- Reconnection behavior.
- Event delivery semantics.
- Client-side state reconciliation.

A disconnected client should be able to recover by querying the authoritative API.

---

# 8. Quality, Reliability, and Performance

## 8.1 Quality Philosophy

DataOrbit v2 should follow comprehensive quality engineering.

Testing is not limited to unit tests.

The platform requires a layered verification strategy covering functional behavior, integration, security, performance, recovery, and deployment.

## 8.2 Testing Layers

| Test type | Purpose |
|---|---|
| Unit | Verify isolated business logic |
| Integration | Verify interactions between components |
| Contract | Verify module and external contracts |
| End-to-end | Verify complete user workflows |
| Security | Verify security controls and attack resistance |
| Performance | Verify throughput and resource behavior |
| Reliability | Verify recovery and failure handling |
| Migration | Verify database and data upgrades |
| Deployment | Verify packaging and operational behavior |

## 8.3 Backend Testing

Backend testing should cover:

- Domain services.
- Application services.
- API contracts.
- Persistence.
- Job state transitions.
- Event behavior.
- Retry and recovery.
- Authorization.
- Migration behavior.

Tests should be deterministic and avoid depending unnecessarily on external services.

## 8.4 Frontend Testing

Frontend testing should cover:

- Component behavior.
- Form validation.
- API integration.
- Pipeline editing.
- Asset browsing.
- Operational dashboards.
- Accessibility.
- Error handling.
- Real-time updates.

## 8.5 Contract Testing

Contract testing should protect the boundaries between domains.

Examples:

- Catalog and ingestion.
- Pipeline and execution.
- Execution and storage.
- Quality and catalog.
- Identity and authorization.
- Connectors and platform services.

Changes to a contract should be deliberate and verified.

## 8.6 End-to-End Testing

End-to-end testing should verify complete lifecycle workflows through the browser, using an automated browser test framework in CI.

Example:

1. Upload a dataset.
2. Detect its format.
3. Validate its schema.
4. Evaluate quality rules.
5. Register the asset.
6. Persist the dataset.
7. Execute a transformation.
8. Register the output.
9. Record lineage.
10. Export the resulting data.

This is the kind of integrated behavior that demonstrates platform completeness.

## 8.7 Reliability Engineering

Reliability requirements include:

- Durable job state.
- Idempotent operations where appropriate.
- Controlled retries.
- Recovery after process interruption.
- Integrity verification.
- Reconciliation.
- Graceful shutdown.
- Safe failure handling.

The system should distinguish between retryable and non-retryable failures.

Retries must not silently create duplicate assets, exports, or other irreversible side effects.

## 8.8 Failure and Recovery Testing

Failure scenarios should include:

- Database interruption.
- Storage interruption.
- Application restart during execution.
- Worker interruption.
- Invalid input.
- Corrupted artifacts.
- Failed external integrations.
- Duplicate requests.
- Network interruption.
- Partial persistence.

Recovery behavior should be documented and verified.

## 8.9 Performance Engineering

Performance should be treated as an engineering requirement from the beginning.

The project should establish measurable budgets and benchmarks for:

- API latency.
- Upload throughput.
- Ingestion throughput.
- Pipeline execution.
- Database queries.
- Catalog search.
- Memory usage.
- CPU usage.
- Concurrent operations.
- Storage operations.

Budgets should be based on measured workloads rather than arbitrary numbers.

## 8.10 Profiling

Profiling should be used to identify real bottlenecks.

Potential areas:

- Database queries.
- Serialization.
- File I/O.
- Memory allocation.
- Pipeline scheduling.
- Data transformation.
- Network communication.

Optimization should be based on evidence.

## 8.11 Accessibility

Accessibility should be part of the design system.

Requirements include:

- Keyboard navigation.
- Screen-reader support.
- Semantic interfaces.
- Sufficient contrast.
- Visible focus states.
- Accessible form validation.
- Clear error communication.

## 8.12 Internationalization

English is the initial supported language.

The architecture should avoid unnecessary assumptions that prevent future internationalization.

However, multilingual support is not an initial v2 requirement.

## 8.13 Continuous Integration

CI should validate the repository consistently.

Expected checks:

- Build verification.
- Backend tests.
- Frontend tests.
- Static analysis.
- Formatting and linting.
- Dependency checks.
- Security checks.
- Contract tests.
- Relevant integration tests.

The exact CI workflow should be aligned with repository tooling and practical execution time.

## 8.14 Release Verification

Before the `v2.0.0` tag, the release build should undergo:

- Full test suite execution.
- Database migration verification.
- Deployment verification.
- Backup and restore verification.
- Security checks.
- Performance benchmarks.
- End-to-end lifecycle verification.
- Documentation review.

A release should not be considered complete based only on a successful build.

---

# 9. Implementation Milestone Roadmap

## 9.1 Development Strategy

DataOrbit v2 will be implemented through defined milestones.

Each milestone should deliver an integrated improvement.

The project should avoid attempting to implement the entire platform simultaneously.

The roadmap represents the intended order of implementation, not fixed delivery dates.

## 9.2 Milestone Overview

| Milestone | Name | Main objective |
|---|---|---|
| M0 | Product and Technical Foundations | Finalize implementation contracts |
| M1 | Platform Kernel and Workspaces | Shared foundations, accounts, workspaces and the new user interface shell |
| M2 | Asset Catalog, Storage and Formats | Unified asset layer and format providers |
| M3 | Unified Ingestion and Data Quality | Complete ingestion with quality evaluation |
| M4 | Pipelines and Batch Execution | Code-defined pipelines with durable execution |
| M5 | Lineage, Delivery and Audit | Connect lifecycle operations and record them |
| M6 | Hardening, Migration and v2.0.0 | Verify platform completeness and release |

## 9.3 M0 — Product and Technical Foundations

**Objective:** Translate the approved architecture into implementation-ready specifications.

**Scope:**

- Review v1 architecture and code.
- Finalize domain boundaries and the module map.
- Define core contracts and database ownership.
- Define one job state model and the migration of v1 jobs.
- Define API, error, event and WebSocket conventions.
- Define the pipeline schema for YAML and JSON.
- Define the v1 migration strategy.
- Set performance budgets from measured v1 workloads.
- Record architecture decision records.
- Create the implementation backlog.

**User interface:** No screens; design system principles and page inventory are drafted.

**Builds on v1:** Nine Maven modules, ADR-0001 to ADR-0006, enforced module dependency rules, the storage API boundary test.

**Completion criteria:** Implementation can begin without repeatedly redesigning foundational boundaries.

## 9.4 M1 — Platform Kernel and Workspaces

**Objective:** Build the shared infrastructure required by all platform domains.

**Scope:**

- Application foundation and module layout.
- Local accounts, sessions, CSRF protection and login rate limiting.
- Workspaces, membership and roles (administrator, member, viewer).
- Tenant context on every workspace resource.
- Centralized configuration with domain-owned validation.
- REST conventions under `/api/v2` with OpenAPI documentation.
- Domain events with a transactional outbox where delivery must be durable.
- WebSocket foundation for real-time updates.
- Structured logging, metrics endpoint and health endpoints.

**User interface:** New design system and application shell: navigation, login, workspace switcher, light and dark themes, keyboard and screen-reader accessibility.

**Builds on v1:** Configuration module, Flyway migrations, safe error envelope, advisory-lock runtime ownership.

**Completion criteria:** A signed-in user works inside a workspace, sees live updates, and every resource carries workspace context.

## 9.5 M2 — Asset Catalog, Storage and Formats

**Objective:** Introduce the unified asset model.

**Scope:**

- Asset identity and asset versions.
- Metadata, tags, owners and metadata search.
- Schema detection, registration, versioning and change detection between versions.
- Storage provider contracts with the local filesystem provider.
- Storage tiers kept per version with their policy revision.
- Format providers for CSV (with dialects), JSON, JSONL and Parquet.
- Deletion with a retention window and verified removal.

**User interface:** Catalog list and search, asset page with versions, schema and storage details.

**Builds on v1:** Storage API, local storage adapter, checksum-verified copy protocol, strict CSV validator, size-based classification.

**Completion criteria:** Users can register, store, version, discover and delete supported data assets.

## 9.6 M3 — Unified Ingestion and Data Quality

**Objective:** Build a complete ingestion workflow and the initial quality framework.

**Scope:**

- Unified file ingestion through the connector contract.
- Staging, format detection and schema validation.
- Dataset registration as an asset version.
- Reusable quality rules and quality reports per version.
- Basic profiling: row counts, empty values, minimum and maximum.
- Ingestion job tracking with retry and recovery.
- Live progress with a percentage.
- Confirmed review actions for stuck uploads, jobs and maintenance tasks.

**User interface:** Ingestion page with live progress, quality report and profile views, review actions.

**Builds on v1:** Three-phase upload, attempt-attributed staging keys, quarantine, reconciliation, drill cards.

**Completion criteria:** Users can ingest supported data, validate it, evaluate quality, and register usable datasets.

## 9.7 M4 — Pipelines and Batch Execution

**Objective:** Introduce code-defined pipelines and durable execution.

**Scope:**

- Pipeline definitions in YAML or JSON, with versions.
- Pipeline validation and dependency graph.
- Execution planning and the embedded executor.
- Native transformations and SQL on embedded DuckDB.
- Durable jobs with retries, timeouts and cancellation.
- Schedules for one-time and recurring runs.
- Execution history.

**User interface:** Pipeline list, definition view, read-only pipeline graph, run history and run details.

**Builds on v1:** Workflow job states, retry and recovery decisions, maintenance scheduler, React Flow diagram.

**Completion criteria:** Users can define, validate, schedule, execute, monitor and recover batch pipelines.

## 9.8 M5 — Lineage, Delivery and Audit

**Objective:** Connect data assets to the operations that create and transform them.

**Scope:**

- Dataset and pipeline input and output lineage.
- Version relationships and run provenance.
- Lineage API and graph visualization.
- File export and download with integrity information.
- Audit log for authentication, membership, deletion, pipeline and export events.
- Overview page.

**User interface:** Lineage graph, export dialog, audit log, overview page.

**Builds on v1:** Event history, download endpoint, policy provenance.

**Completion criteria:** Users can see how datasets are created and transformed, deliver results, and review who did what.

## 9.9 M6 — Hardening, Migration and v2.0.0

**Objective:** Verify that the platform is complete, integrated and ready for release.

**Scope:**

- Full regression, security and performance testing.
- Failure injection and recovery verification.
- v1 migration rehearsal on a copy of a real v1 database and storage root.
- Backup and restore verification.
- Docker Compose package with TLS reverse proxy; images on GitHub Packages.
- Browser end-to-end tests in CI.
- User guide, migration guide and final engineering documentation.
- Dependency upkeep and remaining v1 limitations (L13 to L15).
- Known limitations, release notes and the release checklist.

**User interface:** Full user experience and accessibility review.

**Builds on v1:** Verification matrix, large-file profile, backup and restore scripts, v1 test report format.

**Completion criteria:** The release requirements in section 10.12 are met and `v2.0.0` is tagged.

## 9.10 Planned v3 Roadmap

v3 is the final planned major version. Its milestones are planned at overview level and will be specified in a v3 engineering book.

| Milestone | Name | Main content |
|---|---|---|
| M0 | Foundations and Contract Freeze | Which APIs, pipeline formats and extension points become permanent; v2 deprecations |
| M1 | Visual Pipeline Editor | Drag-and-drop editing over the v2 pipeline model |
| M2 | Connectors and Storage | PostgreSQL, MySQL, REST API and S3-compatible sources, incremental loads, S3 storage provider, resumable uploads |
| M3 | External Processing and Streaming | Spark adapter, streaming ingestion as micro-batches |
| M4 | Governance and Security | OpenID Connect single sign-on, classification, retention policies, sensitive-data masking, column-level lineage, impact analysis |
| M5 | Operations and Analytics | Dashboards, quality and pipeline trends, metrics and tracing, alerts, in-app notifications |
| M6 | Developer Ecosystem | Stable versioned REST API, SDK, CLI, plugin framework |
| M7 | Production Deployment | Hardened Docker Compose package, online backup, tested restore |
| M8 | Final Hardening and v3.0.0 | v2 to v3 migration, verification, final documentation and polish |

After `v3.0.0`, only maintenance follows.

## 9.11 Cross-Cutting Work

The following activities should continue across all milestones:

- Testing.
- Documentation.
- Security.
- Performance.
- Accessibility.
- Observability.
- Architectural consistency.
- CI maintenance.
- Repository hygiene.
- Dependency management.

These are not isolated late-stage activities.

## 9.12 Milestone Acceptance

A milestone should not be considered complete merely because its planned code has been merged.

Each milestone should include:

1. Implemented functionality.
2. Relevant automated tests.
3. Integration verification.
4. Updated documentation.
5. Migration considerations where applicable.
6. Operational considerations.
7. Reviewed acceptance criteria.

## 9.13 Sustainable Development

DataOrbit is an independent project.

The roadmap should therefore be executed with attention to sustainable development.

Recommended practices:

- Complete one milestone at a time.
- Limit concurrent major architectural changes.
- Prefer reusable platform foundations.
- Avoid unnecessary infrastructure.
- Automate repetitive verification.
- Document decisions when they become important.
- Keep each increment usable.
- Reassess implementation effort using actual evidence.

The approved scope describes the destination, not a requirement to build every capability simultaneously.

---

# 10. Engineering and Release Standards

## 10.1 Repository Identity

The repository name is:

`DataOrbit`

The repository is hosted at:

https://github.com/rakshitsharma0402/DataOrbit

## 10.2 Repository Philosophy

The repository should remain understandable, maintainable, and contributor-friendly.

Engineering conventions should favor consistency and clarity over unnecessary process.

## 10.3 Branching

Branches should be created for meaningful units of work.

Issues should be linked to branches when appropriate.

However, an issue does not have to be linked to a branch when the work does not justify a dedicated branch.

Merged branches should not be deleted.

## 10.4 Pull Requests

Pull requests should describe:

- The problem being solved.
- The implementation approach.
- Important design decisions.
- Relevant tests.
- Documentation changes.
- Known limitations.

Review should consider both correctness and architectural consistency.

## 10.5 Merge Strategy

Merge commits are the approved merge strategy.

Squash merging is not the default.

The history should preserve the meaningful development structure of the repository.

## 10.6 Issue Management

Issues should describe actionable work.

Issue templates should remain simple and practical.

A priority system is not required.

Labels and milestones should provide sufficient organization without introducing unnecessary administration.

## 10.7 Documentation

The engineering book belongs in:

`docs/book/v2/`

The v1 handbook remains in `docs/book/`.

Documentation should be updated alongside implementation.

Documentation should distinguish:

- Implemented capabilities.
- Planned capabilities.
- Experimental capabilities.
- Known limitations.

A design document must not imply that an unimplemented capability is available.

## 10.8 Editorial Standards

The engineering book should follow these editorial requirements:

- Professional, explanatory software-engineering style.
- Beginner-friendly explanations without sacrificing technical depth.
- Descriptive headings.
- Clear terminology.
- Readable diagrams.
- Diagrams centered horizontally with centered captions.
- Vector diagrams wherever practical.
- Historical decision numbers only in a compact appendix.
- No conversation-style chapter titles.

## 10.9 Versioning

DataOrbit follows Semantic Versioning.

The v1 stable release remains:

`v1.0.0`

The second major version will be released as:

`v2.0.0`

The release should be created only when its acceptance criteria are satisfied.

As in v1, only the final release is tagged. Milestones and the release candidate are not tagged; `v2.0.0` is the only v2 tag.

No fixed release date is promised.

## 10.10 Backward Compatibility

Compatibility is selective.

The project should preserve valuable v1 capabilities and data where practical.

Breaking changes to APIs, schemas, or internal architecture are permitted when justified.

However, migrations and compatibility requirements must be documented.

## 10.11 Migration Strategy

Migration planning should consider:

- Existing dataset metadata.
- Stored dataset files.
- Historical records.
- Configuration.
- Storage references.
- Checksums.
- Application settings.

Migration should be tested against representative v1 data.

A safe migration process should provide backup and recovery instructions.

## 10.12 Release Requirements

A v2.0.0 release should require:

- Approved scope implemented.
- Core lifecycle integration verified.
- Critical tests passing.
- Security verification completed.
- Performance benchmarks reviewed.
- Migration path documented and tested.
- Docker Compose deployment package verified.
- Backup and restoration verified.
- Documentation completed.
- Known limitations documented.
- Release notes prepared.

## 10.13 Open-Source Community

DataOrbit should remain an open-source project.

Community contributions should be supported through:

- Clear documentation.
- Understandable issue descriptions.
- Consistent contribution standards.
- Reproducible development environments.
- Reviewable pull requests.
- Stable extension contracts.

The distribution channels are GitHub releases and container images on GitHub Packages.

Additional distribution channels can be introduced progressively.

## 10.14 v2 Completion Definition

DataOrbit v2 is complete when it provides an integrated and reliable platform covering the approved data lifecycle.

The following must work together:

- Assets and catalog.
- Ingestion.
- Formats and schemas.
- Data quality.
- Pipelines.
- Execution.
- Storage.
- Lineage.
- Governance.
- Security.
- Observability.
- APIs and developer interfaces.
- Deployment and operational management.

Completeness means coherent integration, not simply a large feature count.

The concrete end-to-end acceptance scenario is defined in section 2.9.

## 10.15 Authorship and Tool Attribution

All contributions are authored and committed under the `rakshitsharma0402` GitHub identity.

Tools used to help write code, documentation or GitHub content, including AI assistants, leave no attribution or watermark anywhere in the project:

- No co-author or session trailers in commit messages.
- No "generated with" footers, tool names or session links in pull requests, issues, comments or reviews.
- No tool identities as commit authors or committers.
- No tool attribution in repository files, documentation or release notes.

Content is written impersonally, without naming who decided or referring to anyone in the third or second person.

---

# Appendix A — Approved Decision Register

This appendix summarizes the approved planning decisions.

Historical decision numbers are retained for traceability, not used as chapter headings.

| No. | Area | Approved direction |
|---:|---|---|
| 1 | Vision | Complete Data Platform |
| 2 | Evolution | Incrementally evolve v1 |
| 3 | Audience | General-purpose |
| 4 | Product direction | Framework and platform |
| 5 | Purpose | Complete data lifecycle environment |
| 6 | Development | Balanced platform development |
| 7 | Architecture | Hybrid, modular monolith initially |
| 8 | Execution | Embedded initially, worker-ready contracts |
| 9 | Pipelines | Visual and code-based unified model |
| 10 | Connectivity | Extensible connector framework |
| 11 | Processing | Native engine and external adapters |
| 12 | Catalog | Progressive metadata catalog |
| 13 | Quality | Progressive quality framework |
| 14 | Interfaces | Web and API in v2; SDK and CLI in v3 |
| 15 | Security | Progressive security with early multi-user design |
| 16 | Deployment | Self-hosted with Docker Compose |
| 17 | Observability | Progressive observability |
| 18 | Extensibility | Progressive extension architecture |
| 19 | Testing | Comprehensive quality strategy |
| 20 | Documentation | Comprehensive documentation and engineering book |
| 21 | Release | Independent v2 milestones and SemVer |
| 22 | Compatibility | Selective backward compatibility |
| 23 | Internal architecture | Domain-oriented modular architecture |
| 24 | Database | PostgreSQL initially |
| 25 | Communication | Direct calls and domain events |
| 26 | API | REST-first, versioned |
| 27 | Configuration | Central foundation, domain-owned validation |
| 28 | Scheduling | Embedded scheduler and durable jobs |
| 29 | Storage | Layered persistence |
| 30 | Formats | Extensible format framework |
| 31 | Asset identity | Unified asset model |
| 32 | Lineage | Progressive lineage |
| 33 | Discovery | Progressive search and discovery |
| 34 | Transformation | Hybrid native, SQL, code, external engines |
| 35 | Schema | Progressive schema management |
| 36 | Processing modes | Batch first, streaming-compatible architecture |
| 37 | Ingestion | Unified ingestion framework |
| 38 | Delivery | Progressive export and destination adapters |
| 39 | Workspaces | Workspace-aware from the beginning |
| 40 | Collaboration | Progressive multi-user collaboration |
| 41 | Governance | Progressive governance |
| 42 | Sensitive data | Early protection foundations |
| 43 | Resources | Progressive resource management |
| 44 | Recovery | Progressive backup and disaster recovery |
| 45 | Infrastructure | Single-host Docker Compose deployment; Kubernetes excluded |
| 46 | Packaging | Docker Compose package with local development support |
| 47 | Tenancy | Flexible isolation strategy |
| 48 | Integrations | Progressive integration ecosystem |
| 49 | Developer experience | REST and OpenAPI in v2; SDK and CLI in v3 |
| 50 | Plugins | Progressive plugin ecosystem |
| 51 | UI/UX | Unified experience for general and advanced users |
| 52 | Dashboard | Unified operational overview |
| 53 | Visualization | Code pipelines with graph view in v2; visual editor in v3 |
| 54 | Real-time | WebSocket/event-driven updates from the beginning |
| 55 | Notifications | In-app, in v3 |
| 56 | Analytics | Overview page in v2; dashboards and analytics in v3 |
| 57 | Internationalization | English initially |
| 58 | Accessibility | Built into the design system |
| 59 | Performance | Performance-first engineering |
| 60 | QA | Comprehensive QA |
| 61 | Distribution | GitHub releases first |
| 62 | Community | Open-source repository |
| 63 | v2 scope | Core platform before v2.0.0; ecosystem in v3 |
| 64 | Development sequence | Milestone-based |
| 65 | Planning deliverables | PRD, architecture blueprint, roadmap |
| 66 | Planning depth | Executive overview and detailed engineering specifications |
| 67 | Version split | v2 core platform; v3 ecosystem and completion, final version |
| 68 | Pipeline format | YAML by default, JSON accepted, one schema |
| 69 | SQL engine | Embedded DuckDB for pipeline SQL; PostgreSQL for metadata |
| 70 | Release tags | Only `v2.0.0`; no milestone or release-candidate tags |
| 71 | API versions | `/api/v2`; `/api/v1` retired after verified migration |
| 72 | User code | Not in v2; plugins only in v3 |
| 73 | Transport security | TLS reverse proxy in the v2 Compose package |
| 74 | User interface | New design system and shell in M1; screens per milestone |
| 75 | v1 limitations | Resolved in v2 as listed in section 2.9 |
| 76 | Attribution | No tool attribution or watermark in commits, pull requests, issues or files (section 10.15) |

---

# Appendix B — Glossary

| Term | Definition |
|---|---|
| Asset | A registered data resource managed by DataOrbit |
| Dataset | A structured collection of data |
| Asset version | A specific identifiable state of an asset |
| Catalog | Central registry of data assets and metadata |
| Connector | Integration that connects an external data source or destination |
| Data ingestion | The process of acquiring and registering data |
| Data quality | Evaluation of data against defined requirements |
| Data lineage | Relationships describing where data originated and how it changed |
| Data provenance | Historical information about data creation and processing |
| Pipeline | A defined workflow of connected data operations |
| Pipeline node | An individual operation within a pipeline |
| Execution | Runtime processing of a pipeline or job |
| Job | A managed unit of executable work |
| Scheduler | Component responsible for triggering work |
| Worker | An execution process that performs assigned jobs |
| Storage provider | An implementation responsible for persisting data or artifacts |
| Schema | A structural definition describing data |
| Schema evolution | Controlled changes to a schema over time |
| Workspace | A logical organizational boundary for resources |
| Tenant | An isolated customer or organizational context |
| RBAC | Role-Based Access Control |
| Governance | Policies and controls governing data management |
| Observability | Understanding system behavior through logs, metrics, traces, and events |
| Plugin | An extension that adds capabilities through defined contracts |
| Modular monolith | An application deployed as one unit but organized into explicit modules |
| Domain event | A record of a significant business occurrence |
| Transactional outbox | A persistence pattern for reliably publishing events |
| Semantic Versioning | Versioning convention using major, minor, and patch numbers |
| Docker Compose | Tool that runs a multi-container application from one configuration file |
| DuckDB | Embedded analytical SQL database engine |
| Reverse proxy | Server that receives client requests, terminates TLS and forwards them to the application |
| YAML | Human-readable data format; YAML 1.2 is a superset of JSON |
| CDC | Change Data Capture |
| API | Application Programming Interface |
| SDK | Software Development Kit |
| CLI | Command-Line Interface |
| OpenAPI | Specification for describing HTTP APIs |
| Parquet | Column-oriented file format for analytical data |
| JSONL | JSON Lines format, with one JSON value per line |

---

# Appendix C — Document Governance

## Document status

This document is the approved planning baseline for DataOrbit v2.

It is not a claim that the described functionality has already been implemented.

## Change management

Changes should be made when:

- New implementation evidence reveals an architectural issue.
- A technical constraint requires a design adjustment.
- A capability needs a more precise specification.
- An approved decision is deliberately revised.
- A milestone requires clarification.

Changes to major architectural principles should be recorded through an Architecture Decision Record (ADR).

## Implementation authority

Implementation details may evolve as engineering work progresses.

However, implementation should remain consistent with the project vision and approved architectural direction unless a deliberate decision changes that direction.

## Relationship with later versions

This book defines the v2 planning baseline.

Version 3 will be the final planned major version of DataOrbit. It adds the external integrations and developer ecosystem outlined in section 9.10, then completes and polishes the platform rather than starting an indefinite expansion cycle.

---

**End of DataOrbit v2.0.0 Engineering Book**

**Project:** DataOrbit  
**Version:** 2.0.0  
**Document status:** Approved Planning Baseline, revision 2  
**Date:** December 12, 2026