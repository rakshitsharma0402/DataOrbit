package io.github.rakshitsharma0402.dataorbit.governance.api;

import java.util.List;
import java.util.Set;

/**
 * The audited actions: the domain event types the audit log records (book 6.9 and 9.8:
 * authentication, accounts, workspaces and membership, deletion, policy, pipeline, export and
 * administrative review events). An action is the event type itself.
 */
public final class AuditActions {

    /** Every audited action, grouped by domain. */
    public static final List<String> ALL = List.of(
            "identity.login.succeeded",
            "identity.login.failed",
            "identity.session.ended",
            "identity.account.created",
            "identity.account.disabled",
            "identity.account.password-changed",
            "identity.workspace.created",
            "identity.membership.added",
            "identity.membership.removed",
            "identity.membership.role-changed",
            "catalog.asset.deleted",
            "catalog.asset-version.deletion-requested",
            "catalog.asset-version.purged",
            "quality.rule-set.defined",
            "pipelines.pipeline.created",
            "pipelines.version.published",
            "pipelines.version.activated",
            "pipelines.run.requested",
            "delivery.export.requested",
            "delivery.export.completed",
            "delivery.export.failed",
            "delivery.download.served",
            "execution.job.cancelled",
            "execution.job.review-retried",
            "execution.maintenance-task.review-retried",
            "execution.maintenance-task.review-closed",
            "ingestion.upload.review-discarded");

    private static final Set<String> AUDITED = Set.copyOf(ALL);

    private AuditActions() {
    }

    /** Whether events of this type are recorded in the audit log. */
    public static boolean isAudited(String eventType) {
        return AUDITED.contains(eventType);
    }
}
