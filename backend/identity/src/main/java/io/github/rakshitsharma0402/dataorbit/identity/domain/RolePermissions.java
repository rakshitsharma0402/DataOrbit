package io.github.rakshitsharma0402.dataorbit.identity.domain;

import static io.github.rakshitsharma0402.dataorbit.kernel.api.Permission.*;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import io.github.rakshitsharma0402.dataorbit.identity.api.Role;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;

/** The permissions each role holds (specification 05, section 3). */
public final class RolePermissions {

    private static final Set<Permission> READ = EnumSet.of(
            WORKSPACE_READ, ASSET_READ, PIPELINE_READ, JOB_READ, LINEAGE_READ, QUALITY_READ);
    private static final Set<Permission> WRITE = EnumSet.of(
            ASSET_WRITE, INGESTION_CREATE, PIPELINE_WRITE, PIPELINE_RUN, EXPORT_CREATE, JOB_CANCEL);
    private static final Set<Permission> ADMINISTER = EnumSet.of(
            ASSET_DELETE, JOB_REVIEW, MEMBERS_MANAGE, WORKSPACE_MANAGE, AUDIT_READ);

    private static final Map<Role, Set<Permission>> BY_ROLE = Map.of(
            Role.VIEWER, union(READ),
            Role.MEMBER, union(READ, WRITE),
            Role.ADMINISTRATOR, union(READ, WRITE, ADMINISTER));

    private RolePermissions() {
    }

    /** Whether the role holds the permission. */
    public static boolean holds(Role role, Permission permission) {
        return BY_ROLE.get(role).contains(permission);
    }

    /** All permissions of the role. */
    public static Set<Permission> of(Role role) {
        return BY_ROLE.get(role);
    }

    @SafeVarargs
    private static Set<Permission> union(Set<Permission>... sets) {
        EnumSet<Permission> all = EnumSet.noneOf(Permission.class);
        for (Set<Permission> set : sets) {
            all.addAll(set);
        }
        return Set.copyOf(all);
    }
}
