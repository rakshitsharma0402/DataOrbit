package io.github.rakshitsharma0402.dataorbit.identity.domain;

import static io.github.rakshitsharma0402.dataorbit.kernel.api.Permission.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.github.rakshitsharma0402.dataorbit.identity.api.Role;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;

/** The table of specification 05, section 3, row by row. */
class RolePermissionsTest {

    private static final Set<Permission> READ = EnumSet.of(
            WORKSPACE_READ, ASSET_READ, PIPELINE_READ, JOB_READ, LINEAGE_READ, QUALITY_READ);
    private static final Set<Permission> WRITE = EnumSet.of(
            ASSET_WRITE, INGESTION_CREATE, PIPELINE_WRITE, PIPELINE_RUN, EXPORT_CREATE, JOB_CANCEL);
    private static final Set<Permission> ADMIN = EnumSet.of(
            ASSET_DELETE, JOB_REVIEW, MEMBERS_MANAGE, WORKSPACE_MANAGE, AUDIT_READ);

    @Test
    void everyPermissionMapsToRolesAsSpecified() {
        for (Permission permission : Permission.values()) {
            boolean read = READ.contains(permission);
            boolean write = WRITE.contains(permission);
            boolean admin = ADMIN.contains(permission);
            assertThat(read || write || admin).as("%s is in the table", permission).isTrue();
            assertThat(RolePermissions.holds(Role.VIEWER, permission)).as("viewer %s", permission).isEqualTo(read);
            assertThat(RolePermissions.holds(Role.MEMBER, permission)).as("member %s", permission).isEqualTo(read || write);
            assertThat(RolePermissions.holds(Role.ADMINISTRATOR, permission)).as("administrator %s", permission).isTrue();
        }
    }
}
