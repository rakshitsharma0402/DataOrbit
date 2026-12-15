package io.github.rakshitsharma0402.dataorbit.governance.application;

import io.github.rakshitsharma0402.dataorbit.governance.api.AuditEntry;
import io.github.rakshitsharma0402.dataorbit.governance.api.AuditFilter;
import io.github.rakshitsharma0402.dataorbit.governance.api.AuditPage;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.time.Instant;

/** The audit log's table, {@code governance_audit_log}. */
public interface AuditRepository {

    /**
     * Records one entry unless its event is already recorded.
     *
     * @param entry      the entry; its {@code sequence} is ignored and assigned by the table
     * @param recordedAt when it is recorded
     * @return whether a row was added (false for a repeated event)
     */
    boolean record(AuditEntry entry, Instant recordedAt);

    /** Entries of the workspace, or of the platform for {@code null}, newest first. */
    AuditPage list(WorkspaceId workspaceId, AuditFilter filter, PageRequest page);
}
