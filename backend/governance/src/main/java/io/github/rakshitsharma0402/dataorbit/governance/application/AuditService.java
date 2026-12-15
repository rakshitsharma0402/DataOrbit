package io.github.rakshitsharma0402.dataorbit.governance.application;

import io.github.rakshitsharma0402.dataorbit.governance.api.AuditFilter;
import io.github.rakshitsharma0402.dataorbit.governance.api.AuditPage;
import io.github.rakshitsharma0402.dataorbit.governance.api.AuditQueries;
import io.github.rakshitsharma0402.dataorbit.governance.api.GovernanceException;
import io.github.rakshitsharma0402.dataorbit.governance.api.PlatformAdministrators;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.KernelErrors;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.util.Objects;

/** Audit queries: workspace records for workspace administrators, platform records for platform administrators. */
public final class AuditService implements AuditQueries {

    private final AuditRepository repository;
    private final AccessControl access;
    private final PlatformAdministrators administrators;

    public AuditService(AuditRepository repository, AccessControl access, PlatformAdministrators administrators) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.access = Objects.requireNonNull(access, "access");
        this.administrators = Objects.requireNonNull(administrators, "administrators");
    }

    @Override
    public AuditPage list(WorkspaceContext context, AuditFilter filter, PageRequest page) {
        access.require(context, Permission.AUDIT_READ);
        return repository.list(context.workspaceId(), filter, page);
    }

    @Override
    public AuditPage listPlatform(AccountId reader, AuditFilter filter, PageRequest page) {
        if (!administrators.isActivePlatformAdministrator(reader)) {
            throw new GovernanceException(KernelErrors.FORBIDDEN,
                    "The platform audit log is available to platform administrators only.");
        }
        return repository.list(null, filter, page);
    }
}
