package io.github.rakshitsharma0402.dataorbit.kernel.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class WorkspaceContextTest {

    @Test
    void carriesWorkspacePrincipalAndCorrelationId() {
        WorkspaceId workspace = WorkspaceId.random();
        AccountId account = AccountId.random();
        CorrelationId correlation = CorrelationId.random();

        WorkspaceContext context = new WorkspaceContext(workspace, Principal.account(account), correlation);

        assertThat(context.workspaceId()).isEqualTo(workspace);
        assertThat(context.principal()).isEqualTo(new Principal.AccountPrincipal(account));
        assertThat(context.correlationId()).isEqualTo(correlation);
        assertThat(WorkspaceContext.system(workspace, correlation).principal()).isSameAs(Principal.SYSTEM);
    }

    @Test
    void everyPartIsRequired() {
        assertThatThrownBy(() -> new WorkspaceContext(null, Principal.SYSTEM, CorrelationId.random()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WorkspaceContext(WorkspaceId.random(), null, CorrelationId.random()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WorkspaceContext(WorkspaceId.random(), Principal.SYSTEM, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void permissionCodesFollowTheSpecification() {
        assertThat(Permission.ASSET_READ.code()).isEqualTo("asset.read");
        assertThat(Permission.MEMBERS_MANAGE.code()).isEqualTo("members.manage");
        assertThat(Permission.values()).hasSize(17);
    }

    @Test
    void errorsKeepTheirCodeAndCarryNoStackTrace() {
        WorkspaceId workspace = WorkspaceId.random();
        WorkspaceNotFoundException notFound = new WorkspaceNotFoundException(workspace);
        assertThat(notFound.errorCode()).isEqualTo(KernelErrors.WORKSPACE_NOT_FOUND);
        assertThat(notFound.resource()).contains(ResourceRef.of("WORKSPACE", workspace));
        assertThat(notFound.getStackTrace()).isEmpty();
        assertThat(new AccessDeniedException(Permission.ASSET_DELETE).getMessage()).contains("asset.delete");
    }
}
