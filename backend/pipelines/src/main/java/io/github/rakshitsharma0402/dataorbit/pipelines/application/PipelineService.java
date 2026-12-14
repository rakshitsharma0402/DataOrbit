package io.github.rakshitsharma0402.dataorbit.pipelines.application;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PipelineId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Principal;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.NewDefinition;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineCommands;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineDefinitionInvalidException;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineErrors;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineException;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineQueries;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineVersionView;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineView;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.SourceFormat;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.ValidationResult;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.ValidationState;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.PipelineRepository.StoredVersion;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.Canonical;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.DefinitionValidator;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.GraphViews;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineDefinition;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pipelines and versions (specification 02, section 2.7; specification 06). Parsing and validation
 * happen before the transaction, which only stores the version, moves the active version and writes the
 * outbox events.
 */
public final class PipelineService implements PipelineCommands, PipelineQueries {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final PipelineRepository repository;
    private final DefinitionValidator validator;
    private final DomainEventPublisher events;
    private final AccessControl access;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final List<PublishListener> listeners;

    /**
     * Called inside the publishing transaction after a version became active, so other facts that
     * follow the active version (the schedules of #116) change atomically with it.
     */
    @FunctionalInterface
    public interface PublishListener {
        void activated(WorkspaceContext context, PipelineView pipeline, PipelineDefinition definition, Instant now);
    }

    public PipelineService(PipelineRepository repository, DefinitionValidator validator, DomainEventPublisher events,
            AccessControl access, TransactionOperations transactions, Clock clock, List<PublishListener> listeners) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.validator = Objects.requireNonNull(validator, "validator");
        this.events = Objects.requireNonNull(events, "events");
        this.access = Objects.requireNonNull(access, "access");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.listeners = List.copyOf(listeners);
    }

    @Override
    public PipelineVersionView create(WorkspaceContext context, NewDefinition definition) {
        access.require(context, Permission.PIPELINE_WRITE);
        DefinitionValidator.Checked checked = validator.check(definition.format(), definition.text());
        if (!checked.valid()) {
            throw new PipelineDefinitionInvalidException(checked.errors());
        }
        PipelineDefinition parsed = checked.definition();
        PipelineId pipelineId = PipelineId.random();
        try {
            return transactions.execute(status -> {
                Instant now = now();
                if (repository.findByName(context.workspaceId(), parsed.name()).isPresent()) {
                    throw nameTaken();
                }
                repository.insertPipeline(context.workspaceId(), pipelineId, parsed.name(), parsed.description(),
                        actor(context), now);
                publish(context, "pipelines.pipeline.created", pipelineId.value(), now, Map.of("name", parsed.name()));
                return store(context, pipelineId, definition, checked, now);
            });
        } catch (DuplicateKeyException e) {
            throw nameTaken();
        }
    }

    @Override
    public PipelineVersionView publishVersion(WorkspaceContext context, PipelineId pipelineId, NewDefinition definition) {
        access.require(context, Permission.PIPELINE_WRITE);
        PipelineView pipeline = find(context, pipelineId);
        DefinitionValidator.Checked checked = validator.check(definition.format(), definition.text());
        if (checked.valid() && !checked.definition().name().equals(pipeline.name())) {
            checked = new DefinitionValidator.Checked(checked.parsed(), checked.canonical(), checked.definition(), null,
                    List.of(new FieldError("/name", "NAME_MISMATCH",
                            "The name must stay '" + pipeline.name() + "'; a new name is a new pipeline.")));
        }
        if (!checked.valid() && !definition.draft()) {
            throw new PipelineDefinitionInvalidException(checked.errors());
        }
        DefinitionValidator.Checked result = checked;
        return transactions.execute(status -> {
            if (repository.lockPipeline(context.workspaceId(), pipelineId).isEmpty()) {
                throw notFound();
            }
            return store(context, pipelineId, definition, result, now());
        });
    }

    @Override
    public PipelineVersionView activate(WorkspaceContext context, PipelineId pipelineId, int versionNumber) {
        access.require(context, Permission.PIPELINE_WRITE);
        return transactions.execute(status -> {
            if (repository.lockPipeline(context.workspaceId(), pipelineId).isEmpty()) {
                throw notFound();
            }
            StoredVersion version = repository.version(context.workspaceId(), pipelineId, versionNumber)
                    .orElseThrow(PipelineService::versionNotFound);
            if (version.validationState() != ValidationState.VALID) {
                throw new PipelineException(PipelineErrors.PIPELINE_VERSION_INVALID,
                        "Only a valid version can be the active one.",
                        new ResourceRef(PipelineException.PIPELINE_VERSION, version.versionId()));
            }
            activate(context, pipelineId, version, now());
            return view(context, version);
        });
    }

    @Override
    public ValidationResult validate(WorkspaceContext context, SourceFormat format, String text) {
        access.require(context, Permission.PIPELINE_READ);
        DefinitionValidator.Checked checked = validator.check(format, text);
        if (!checked.valid()) {
            return new ValidationResult(false, null, null, checked.errors(), null);
        }
        return new ValidationResult(true, checked.definition().name(), Canonical.sha256(checked.canonical()),
                List.of(), GraphViews.of(checked.definition()));
    }

    private PipelineVersionView store(WorkspaceContext context, PipelineId pipelineId, NewDefinition definition,
            DefinitionValidator.Checked checked, Instant now) {
        int number = repository.nextVersionNumber(pipelineId);
        boolean valid = checked.valid();
        StoredVersion version = new StoredVersion(UUID.randomUUID(), pipelineId, number, definition.format(),
                definition.text(), valid ? Canonical.text(checked.canonical()) : null, 1,
                valid ? Canonical.sha256(checked.canonical()) : null,
                valid ? ValidationState.VALID : ValidationState.INVALID, checked.errors(), actor(context), now);
        repository.insertVersion(context.workspaceId(), version);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("pipelineId", pipelineId.toString());
        data.put("versionNumber", number);
        data.put("validationState", version.validationState().name());
        data.put("draft", definition.draft());
        publish(context, "pipelines.version.published", version.versionId(), now, data);
        if (valid && !definition.draft()) {
            activate(context, pipelineId, version, now);
        }
        return view(context, version);
    }

    private void activate(WorkspaceContext context, PipelineId pipelineId, StoredVersion version, Instant now) {
        PipelineDefinition definition = definitionOf(version);
        if (!repository.activate(context.workspaceId(), pipelineId, version.versionId(), definition.description(), now)) {
            throw notFound();
        }
        PipelineView pipeline = repository.find(context.workspaceId(), pipelineId).orElseThrow(PipelineService::notFound);
        for (PublishListener listener : listeners) {
            listener.activated(context, pipeline, definition, now);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("pipelineId", pipelineId.toString());
        data.put("versionNumber", version.versionNumber());
        publish(context, "pipelines.version.activated", version.versionId(), now, data);
    }

    /** The definition of a stored valid version, read from its canonical form. */
    public static PipelineDefinition definitionOf(StoredVersion version) {
        return PipelineDefinition.read(canonical(version.canonical()));
    }

    private static JsonNode canonical(String stored) {
        // JSONB keeps its own key order; the canonical form is sorted again when read.
        return Canonical.of(JSON.readTree(stored));
    }

    @Override
    public Page<PipelineView> list(WorkspaceContext context, PageRequest page) {
        access.require(context, Permission.PIPELINE_READ);
        return Page.of(repository.list(context.workspaceId(), page), page, repository.count(context.workspaceId()));
    }

    @Override
    public PipelineView find(WorkspaceContext context, PipelineId pipelineId) {
        access.require(context, Permission.PIPELINE_READ);
        return repository.find(context.workspaceId(), pipelineId).orElseThrow(PipelineService::notFound);
    }

    @Override
    public Page<PipelineVersionView> versions(WorkspaceContext context, PipelineId pipelineId, PageRequest page) {
        find(context, pipelineId);
        List<PipelineVersionView> items = new ArrayList<>();
        for (StoredVersion version : repository.versions(context.workspaceId(), pipelineId, page)) {
            items.add(view(context, version));
        }
        return Page.of(items, page, repository.countVersions(context.workspaceId(), pipelineId));
    }

    @Override
    public PipelineVersionView findVersion(WorkspaceContext context, PipelineId pipelineId, int versionNumber) {
        find(context, pipelineId);
        return view(context, repository.version(context.workspaceId(), pipelineId, versionNumber)
                .orElseThrow(PipelineService::versionNotFound));
    }

    @Override
    public Optional<PipelineVersionView> findVersion(WorkspaceContext context, UUID versionId) {
        access.require(context, Permission.PIPELINE_READ);
        return repository.version(context.workspaceId(), versionId).map(v -> view(context, v));
    }

    private PipelineVersionView view(WorkspaceContext context, StoredVersion version) {
        PipelineView pipeline = repository.find(context.workspaceId(), version.pipelineId())
                .orElseThrow(PipelineService::notFound);
        boolean valid = version.validationState() == ValidationState.VALID;
        String canonical = valid ? Canonical.text(canonical(version.canonical())) : null;
        return new PipelineVersionView(version.versionId(), version.pipelineId(), version.versionNumber(),
                version.sourceFormat(), version.sourceText(), canonical, version.schemaVersion(), version.sha256(),
                version.validationState(), version.validationErrors(),
                valid ? GraphViews.of(definitionOf(version)) : null,
                version.versionId().equals(pipeline.activeVersionId()), version.createdBy(), version.createdAt());
    }

    private void publish(WorkspaceContext context, String type, UUID resource, Instant now, Map<String, Object> data) {
        String resourceType = type.startsWith("pipelines.pipeline.") ? PipelineException.PIPELINE
                : PipelineException.PIPELINE_VERSION;
        events.publish(DomainEvent.of(type, now, context.workspaceId(), context.principal(), context.correlationId(),
                new ResourceRef(resourceType, resource), data));
    }

    private static AccountId actor(WorkspaceContext context) {
        return context.principal() instanceof Principal.AccountPrincipal account ? account.accountId() : null;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    static PipelineException notFound() {
        return new PipelineException(PipelineErrors.PIPELINE_NOT_FOUND, "The pipeline does not exist.", null);
    }

    static PipelineException versionNotFound() {
        return new PipelineException(PipelineErrors.PIPELINE_VERSION_NOT_FOUND, "The pipeline version does not exist.",
                null);
    }

    private static PipelineException nameTaken() {
        return new PipelineException(PipelineErrors.PIPELINE_NAME_TAKEN,
                "The workspace already has a pipeline with this name.", null);
    }
}
