package io.github.rakshitsharma0402.dataorbit.quality.application;

import io.github.rakshitsharma0402.dataorbit.formats.api.DataRecord;
import io.github.rakshitsharma0402.dataorbit.formats.api.RecordReader;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Principal;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.quality.api.ProfileView;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityEvaluation;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityEvaluator;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityOutcome;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityQueries;
import io.github.rakshitsharma0402.dataorbit.quality.api.ReportView;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleDefinition;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleResult;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleSetCommands;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleSetView;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleView;
import io.github.rakshitsharma0402.dataorbit.quality.domain.RecordEvaluation;
import io.github.rakshitsharma0402.dataorbit.quality.domain.RuleValidation;
import java.io.IOException;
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
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Rule sets, evaluation and reports (specification 02, section 2.4). Evaluation reads records with no
 * transaction open; the report and profile are recorded in the caller's finalize transaction, beside
 * the version they describe.
 */
public final class QualityService implements RuleSetCommands, QualityEvaluator, QualityQueries {

    static final String ASSET = "ASSET";
    static final String ASSET_VERSION = "ASSET_VERSION";

    private final QualityRepository repository;
    private final DomainEventPublisher events;
    private final AccessControl access;
    private final TransactionOperations transactions;
    private final Clock clock;

    public QualityService(QualityRepository repository, DomainEventPublisher events, AccessControl access,
            TransactionOperations transactions, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.events = Objects.requireNonNull(events, "events");
        this.access = Objects.requireNonNull(access, "access");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public RuleSetView define(WorkspaceContext context, AssetId assetId, List<RuleDefinition> rules) {
        access.require(context, Permission.ASSET_WRITE);
        Objects.requireNonNull(assetId, "assetId");
        List<FieldError> problems = RuleValidation.problems(rules);
        if (!problems.isEmpty()) {
            throw new InvalidRequestException("The quality rules are invalid.", problems);
        }
        AccountId createdBy = context.principal() instanceof Principal.AccountPrincipal account
                ? account.accountId() : null;
        return transactions.execute(status -> {
            Instant now = now();
            int revision = repository.lockNextRevision(context.workspaceId(), assetId);
            List<RuleView> views = new ArrayList<>(rules.size());
            for (int i = 0; i < rules.size(); i++) {
                views.add(new RuleView(UUID.randomUUID(), i, rules.get(i)));
            }
            RuleSetView ruleSet = new RuleSetView(UUID.randomUUID(), assetId, revision, views, now);
            repository.insertRuleSet(context.workspaceId(), ruleSet, createdBy);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("ruleSetId", ruleSet.ruleSetId().toString());
            data.put("revision", revision);
            data.put("ruleCount", views.size());
            events.publish(DomainEvent.of("quality.rule-set.defined", now, context.workspaceId(),
                    context.principal(), context.correlationId(), new ResourceRef(ASSET, assetId.value()), data));
            return ruleSet;
        });
    }

    @Override
    public QualityEvaluation evaluate(WorkspaceContext context, AssetId assetId, RecordReader reader)
            throws IOException {
        Objects.requireNonNull(context, "context");
        try (RecordReader records = reader) {
            Session evaluation = start(context, assetId);
            Optional<DataRecord> next;
            while ((next = records.next()).isPresent()) {
                evaluation.accept(next.get());
            }
            return evaluation.finish();
        }
    }

    @Override
    public Session start(WorkspaceContext context, AssetId assetId) {
        Objects.requireNonNull(context, "context");
        RuleSetView ruleSet = assetId == null ? null
                : repository.currentRuleSet(context.workspaceId(), assetId)
                        .filter(set -> !set.rules().isEmpty()).orElse(null);
        RecordEvaluation evaluation = new RecordEvaluation(ruleSet);
        return new Session() {
            @Override
            public void accept(DataRecord record) {
                evaluation.accept(record);
            }

            @Override
            public void record(long line, List<String> names, List<String> values) {
                evaluation.accept(line, names, values);
            }

            @Override
            public QualityEvaluation finish() {
                return evaluation.finish();
            }
        };
    }

    @Override
    public ReportView record(WorkspaceContext context, AssetVersionId versionId, JobId jobId,
            QualityEvaluation evaluation) {
        Objects.requireNonNull(versionId, "versionId");
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("quality reports are recorded only inside the caller's finalize transaction");
        }
        Instant now = now();
        UUID reportId = UUID.randomUUID();
        repository.insertReport(context.workspaceId(), reportId, versionId, jobId, evaluation, now);
        repository.insertProfile(context.workspaceId(), versionId, evaluation, now);
        long failed = evaluation.results().stream().filter(r -> r.status() == QualityOutcome.FAILED).count();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reportId", reportId.toString());
        data.put("outcome", evaluation.outcome().name());
        data.put("ruleCount", evaluation.results().size());
        data.put("failedRules", failed);
        data.put("rowCount", evaluation.rowCount());
        if (jobId != null) {
            data.put("jobId", jobId.toString());
        }
        ResourceRef version = new ResourceRef(ASSET_VERSION, versionId.value());
        events.publish(DomainEvent.of("quality.report.recorded", now, context.workspaceId(), context.principal(),
                context.correlationId(), version, data));
        if (evaluation.outcome() != QualityOutcome.PASSED) {
            events.publish(DomainEvent.of("quality.evaluation.failed", now, context.workspaceId(),
                    context.principal(), context.correlationId(), version, data));
        }
        List<ReportView.Entry> entries = new ArrayList<>();
        if (evaluation.ruleSet() != null) {
            List<RuleView> rules = evaluation.ruleSet().rules();
            List<RuleResult> results = evaluation.results();
            for (int i = 0; i < rules.size(); i++) {
                entries.add(new ReportView.Entry(rules.get(i), results.get(i)));
            }
        }
        RuleSetView ruleSet = evaluation.ruleSet();
        return new ReportView(reportId, versionId, ruleSet == null ? null : ruleSet.ruleSetId(),
                ruleSet == null ? null : ruleSet.revision(), jobId, evaluation.outcome(), entries, now);
    }

    @Override
    public Optional<RuleSetView> currentRuleSet(WorkspaceContext context, AssetId assetId) {
        access.require(context, Permission.QUALITY_READ);
        return repository.currentRuleSet(context.workspaceId(), assetId);
    }

    @Override
    public List<ReportView> reportsForVersion(WorkspaceContext context, AssetVersionId versionId) {
        access.require(context, Permission.QUALITY_READ);
        return repository.reportsForVersion(context.workspaceId(), versionId);
    }

    @Override
    public Optional<ProfileView> profile(WorkspaceContext context, AssetVersionId versionId) {
        access.require(context, Permission.QUALITY_READ);
        return repository.profile(context.workspaceId(), versionId);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
