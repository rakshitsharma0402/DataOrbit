package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;
import io.github.rakshitsharma0402.dataorbit.governance.application.AuditRecorder;
import io.github.rakshitsharma0402.dataorbit.kernel.api.EventId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PublishedEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.kernel.infrastructure.OutboxRelay;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The audit log (#121): audited events are recorded once from the outbox, rows cannot be changed,
 * only workspace administrators read a workspace's records and only platform administrators the
 * platform records, and the filters by actor, action, resource and time.
 */
class AuditApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final byte[] ORDERS = "order_id,region,amount\n1,north,12.5\n".getBytes(StandardCharsets.UTF_8);

    @Test
    void administratorsReviewWhoDidWhatWithFilters() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace;
            String adminId = accountId(api, "admin");
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "orders.csv",
                    "targetAssetName", "Orders 2026"), ORDERS);
            String assetId = api.jdbc().sql("SELECT asset_id::text FROM catalog_assets").query(String.class).single();
            assertThat(api.post(admin, base + "/assets/" + assetId + "/versions/1/exports", null).statusCode())
                    .isEqualTo(202);
            String viewerId = api.createAccount(admin, "viewer", "viewer-password-1234");
            api.addMember(admin, workspace, viewerId, "VIEWER");
            String memberId = api.createAccount(admin, "member", "member-password-1234");
            api.addMember(admin, workspace, memberId, "MEMBER");
            assertThat(api.delete(admin, base + "/assets/" + assetId + "/versions/1").statusCode()).isEqualTo(202);
            deliver(api);

            JsonNode log = read(api, admin, base + "/audit-log");
            List<String> actions = actions(log);
            assertThat(actions).contains("delivery.export.requested", "identity.membership.added",
                    "catalog.asset-version.deletion-requested")
                    // Not audited: job progress and catalog registration.
                    .doesNotContain("execution.job.started", "catalog.asset.registered", "identity.login.succeeded");
            assertThat(actions.indexOf("catalog.asset-version.deletion-requested")).isZero();
            JsonNode deletion = log.get("items").get(0);
            assertThat(deletion.get("actorType").asString()).isEqualTo("ACCOUNT");
            assertThat(deletion.get("actorAccountId").asString()).isEqualTo(adminId);
            assertThat(deletion.get("workspaceId").asString()).isEqualTo(workspace);
            assertThat(deletion.get("resourceType").isString()).isTrue();
            assertThat(deletion.get("correlationId").isString()).isTrue();
            assertThat(deletion.get("details").isObject()).isTrue();
            assertThat(log.get("nextSequence").asLong()).isEqualTo(deletion.get("sequence").asLong());
            assertThat(log.toString()).doesNotContain("north", api.root.toString());

            // Filters: action, actor, resource and time; all must match.
            JsonNode members = read(api, admin, base + "/audit-log?action=identity.membership.added");
            assertThat(actions(members)).containsOnly("identity.membership.added").hasSizeGreaterThanOrEqualTo(2);
            assertThat(read(api, admin, base + "/audit-log?actor=" + viewerId).get("items")).isEmpty();
            JsonNode byAdmin = read(api, admin, base + "/audit-log?actor=" + adminId);
            assertThat(byAdmin.get("items")).isNotEmpty()
                    .allSatisfy(item -> assertThat(item.get("actorAccountId").asString()).isEqualTo(adminId));
            JsonNode resource = read(api, admin, base + "/audit-log?resourceType=" + deletion.get("resourceType")
                    .asString() + "&resourceId=" + deletion.get("resourceId").asString());
            assertThat(actions(resource)).contains("catalog.asset-version.deletion-requested");
            String later = encode(Instant.now().plusSeconds(3600).toString());
            assertThat(read(api, admin, base + "/audit-log?from=" + later).get("items")).isEmpty();
            assertThat(read(api, admin, base + "/audit-log?to=" + later).get("items")).hasSize(log.get("items").size());
            assertThat(read(api, admin, base + "/audit-log?size=2").get("items")).hasSize(2);

            // Following the log: only what was recorded after nextSequence.
            long next = log.get("nextSequence").asLong();
            JsonNode none = read(api, admin, base + "/audit-log?afterSequence=" + next);
            assertThat(none.get("items")).isEmpty();
            assertThat(none.get("nextSequence").asLong()).isEqualTo(next);
            api.post(admin, base + "/members/" + memberId + "/role", V2Api.json(Map.of("role", "VIEWER")));
            api.post(admin, base + "/assets/" + assetId + "/versions/1/exports", null);
            deliver(api);
            JsonNode newer = read(api, admin, base + "/audit-log?afterSequence=" + next);
            assertThat(newer.get("items")).isNotEmpty();
            assertThat(newer.get("items")).allSatisfy(item -> assertThat(item.get("sequence").asLong()).isGreaterThan(next));

            // Bad parameters.
            for (String bad : List.of("actor=nope", "from=yesterday", "afterSequence=-1", "afterSequence=x",
                    "from=2026-12-15T10:00:00Z&to=2026-12-15T09:00:00Z", "unknown=1", "size=500", "action=")) {
                assertThat(api.get(admin, base + "/audit-log?" + bad).statusCode()).as(bad).isEqualTo(400);
            }

            // Only workspace administrators; a non-member does not learn the workspace exists.
            Client viewer = api.signIn("viewer", "viewer-password-1234");
            Client member = api.signIn("member", "member-password-1234");
            assertThat(api.get(viewer, base + "/audit-log").statusCode()).isEqualTo(403);
            assertThat(api.get(member, base + "/audit-log").statusCode()).isEqualTo(403);
            String other = V2Api.field(api.post(admin, "/api/v2/workspaces",
                    V2Api.json(Map.of("slug", "audit-other", "name", "Other"))).body(), "workspaceId");
            assertThat(api.get(viewer, "/api/v2/workspaces/" + other + "/audit-log").statusCode()).isEqualTo(404);
            deliver(api);
            // Another workspace's log holds only its own records (its creation and first member).
            JsonNode otherLog = read(api, admin, "/api/v2/workspaces/" + other + "/audit-log");
            assertThat(actions(otherLog)).containsOnly("identity.workspace.created", "identity.membership.added");
            assertThat(otherLog.get("items")).allSatisfy(item -> assertThat(item.get("workspaceId").asString()).isEqualTo(other));

            // The platform log: sign-in and accounts, for platform administrators only.
            JsonNode platform = read(api, admin, "/api/v2/audit-log");
            assertThat(actions(platform)).contains("identity.login.succeeded", "identity.account.created")
                    .doesNotContain("delivery.export.requested", "identity.workspace.created");
            assertThat(platform.get("items")).allSatisfy(item -> assertThat(item.get("workspaceId").isNull()).isTrue());
            assertThat(read(api, admin, "/api/v2/audit-log?action=identity.login.succeeded&actor=" + viewerId)
                    .get("items")).hasSize(1);
            assertThat(api.get(viewer, "/api/v2/audit-log").statusCode()).isEqualTo(403);
            assertThat(api.login("viewer", "wrong-password-1234").statusCode()).isEqualTo(401);
            deliver(api);
            JsonNode failed = read(api, admin, "/api/v2/audit-log?action=identity.login.failed");
            assertThat(failed.get("items")).hasSize(1);
            assertThat(failed.toString()).doesNotContain("wrong-password-1234");

            JsonNode audited = read(viewer, api, "/api/v2/audit-actions");
            assertThat(audited.get("items").toString()).contains("delivery.export.requested", "identity.login.failed");
        }
    }

    @Test
    void recordsAreKeptOnceAndCannotBeChanged() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            String workspace = api.defaultWorkspace();
            AuditRecorder recorder = api.app.getBean(AuditRecorder.class);
            deliver(api);
            long before = count(api);
            Map<String, Object> envelope = new HashMap<>();
            envelope.put("occurredAt", "2026-12-15T10:00:00Z");
            envelope.put("actor", Map.of("type", "SYSTEM"));
            envelope.put("correlationId", UUID.randomUUID().toString());
            envelope.put("subject", Map.of("type", "EXPORT", "id", UUID.randomUUID().toString()));
            Map<String, Object> data = new HashMap<>();
            data.put("state", "FAILED");
            data.put("failureCode", null);
            envelope.put("data", data);
            PublishedEvent event = new PublishedEvent(EventId.random(), "delivery.export.failed", 1,
                    WorkspaceId.parse(workspace), envelope);

            // At-least-once delivery: the same event twice is one record.
            recorder.on(event);
            recorder.on(event);
            assertThat(count(api)).isEqualTo(before + 1);
            // Events that are not audited are not recorded.
            recorder.on(new PublishedEvent(EventId.random(), "execution.job.started", 2, WorkspaceId.parse(workspace),
                    envelope));
            assertThat(count(api)).isEqualTo(before + 1);

            JsonNode recorded = read(api, api.admin(), "/api/v2/workspaces/" + workspace
                    + "/audit-log?action=delivery.export.failed");
            assertThat(recorded.get("items")).hasSize(1);
            assertThat(recorded.get("items").get(0).get("actorType").asString()).isEqualTo("SYSTEM");
            assertThat(recorded.get("items").get(0).get("actorAccountId").isNull()).isTrue();
            assertThat(recorded.get("items").get(0).get("details").get("state").asString()).isEqualTo("FAILED");

            // Append-only: no update, delete or truncate.
            deliver(api);
            long kept = count(api);
            for (String sql : List.of("UPDATE governance_audit_log SET action = 'x'",
                    "DELETE FROM governance_audit_log", "TRUNCATE governance_audit_log")) {
                assertThatThrownBy(() -> api.jdbc().sql(sql).update()).as(sql).isInstanceOf(DataAccessException.class);
            }
            assertThat(count(api)).isEqualTo(kept);
        }
    }

    private static void deliver(V2Api api) {
        api.app.getBean(OutboxRelay.class).deliverPending();
    }

    private static long count(V2Api api) {
        return api.jdbc().sql("SELECT count(*) FROM governance_audit_log").query(Long.class).single();
    }

    private static String accountId(V2Api api, String username) {
        return api.jdbc().sql("SELECT account_id::text FROM identity_accounts WHERE username = :name")
                .param("name", username).query(String.class).single();
    }

    private static JsonNode read(V2Api api, Client client, String path) throws Exception {
        var response = api.get(client, path);
        assertThat(response.statusCode()).as(path + " " + response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static JsonNode read(Client client, V2Api api, String path) throws Exception {
        return read(api, client, path);
    }

    private static List<String> actions(JsonNode page) {
        List<String> actions = new ArrayList<>();
        page.get("items").forEach(item -> actions.add(item.get("action").asString()));
        return actions;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
