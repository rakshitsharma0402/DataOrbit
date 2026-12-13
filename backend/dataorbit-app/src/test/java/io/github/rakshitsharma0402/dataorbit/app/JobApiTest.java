package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobCommands;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.NewJob;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

/** The job endpoints of {@code /api/v2} (#107): list, find, attempts, history and cancel with permissions. */
class JobApiTest {

    private static final String PASSWORD = "job-api-password-1";

    @Test
    void jobsAreReadableByEveryRoleAndCancelledByMembers() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            api.addMember(admin, workspace, api.createAccount(admin, "viewer", PASSWORD), "VIEWER");
            api.addMember(admin, workspace, api.createAccount(admin, "member", PASSWORD), "MEMBER");
            Client viewer = api.signIn("viewer", PASSWORD);
            Client member = api.signIn("member", PASSWORD);
            JobId job = createJob(api, workspace);
            String base = "/api/v2/workspaces/" + workspace + "/jobs";

            for (Client client : new Client[] {viewer, member, admin}) {
                assertThat(api.get(client, base).body()).contains(job.toString(), "\"state\":\"QUEUED\"");
            }
            assertThat(api.get(viewer, base + "?state=QUEUED").body()).contains(job.toString());
            assertThat(api.get(viewer, base + "?state=SUCCEEDED").body()).doesNotContain(job.toString());
            assertThat(api.get(viewer, base + "?state=NOPE").statusCode()).isEqualTo(400);
            assertThat(api.get(viewer, base + "?unknown=1").statusCode()).isEqualTo(400);
            assertThat(api.get(viewer, base + "/" + job).body()).contains("\"kind\":\"INGESTION\"");
            assertThat(api.get(viewer, base + "/" + job + "/attempts").body()).isEqualTo("{\"items\":[]}");
            HttpResponse<String> events = api.get(viewer, base + "/" + job + "/events");
            assertThat(events.body()).contains("JOB_CREATED", "\"nextSequence\":");
            assertThat(api.get(viewer, base + "/" + UUID.randomUUID()).statusCode()).isEqualTo(404);
            assertThat(api.get(viewer, base + "/not-a-uuid").body()).contains("JOB_NOT_FOUND");

            HttpResponse<String> refused = api.post(viewer, base + "/" + job + "/cancel", null);
            assertThat(refused.statusCode()).isEqualTo(403);
            assertThat(refused.body()).contains("job.cancel");
            HttpResponse<String> cancelled = api.post(member, base + "/" + job + "/cancel", null);
            assertThat(cancelled.statusCode()).isEqualTo(200);
            assertThat(cancelled.body()).contains("\"state\":\"CANCELLED\"");
            HttpResponse<String> again = api.post(member, base + "/" + job + "/cancel", null);
            assertThat(again.statusCode()).isEqualTo(409);
            assertThat(again.body()).contains("JOB_ALREADY_FINISHED");
            String after = api.get(viewer, base + "/" + job + "/events?afterSequence=0&limit=1").body();
            assertThat(after).contains("JOB_CREATED").doesNotContain("JOB_CANCELLED");
        }
    }

    private static JobId createJob(V2Api api, String workspace) {
        WorkspaceId id = WorkspaceId.parse(workspace);
        return api.app.getBean(TransactionTemplate.class).execute(status -> api.app.getBean(JobCommands.class)
                .create(WorkspaceContext.system(id, CorrelationId.random()),
                        new NewJob(id, JobKind.INGESTION, UUID.randomUUID(), Map.of())));
    }
}
