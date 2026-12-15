package io.github.rakshitsharma0402.dataorbit.governance.infrastructure;

import io.github.rakshitsharma0402.dataorbit.governance.api.AuditEntry;
import io.github.rakshitsharma0402.dataorbit.governance.api.AuditFilter;
import io.github.rakshitsharma0402.dataorbit.governance.api.AuditPage;
import io.github.rakshitsharma0402.dataorbit.governance.application.AuditRepository;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.EventId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** The audit log with JdbcClient (ADR-0001). Only {@code governance_} tables. */
public final class JdbcAuditRepository implements AuditRepository {

    private static final TypeReference<Map<String, Object>> DETAILS = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public JdbcAuditRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.json = Objects.requireNonNull(json, "json");
    }

    @Override
    public boolean record(AuditEntry entry, Instant recordedAt) {
        return jdbc.sql("""
                INSERT INTO governance_audit_log (event_id, workspace_id, actor_type, actor_account_id, action,
                                                  resource_type, resource_id, occurred_at, recorded_at,
                                                  correlation_id, details)
                VALUES (:event, :workspace, :actorType, :actor, :action, :resourceType, :resourceId, :occurred,
                        :recorded, :correlation, CAST(:details AS jsonb))
                ON CONFLICT (event_id) DO NOTHING
                """)
                .param("event", entry.eventId().value())
                .param("workspace", entry.workspaceId() == null ? null : entry.workspaceId().value())
                .param("actorType", entry.actorType())
                .param("actor", entry.actorAccountId() == null ? null : entry.actorAccountId().value())
                .param("action", entry.action())
                .param("resourceType", entry.resourceType())
                .param("resourceId", entry.resourceId())
                .param("occurred", Timestamp.from(entry.occurredAt()))
                .param("recorded", Timestamp.from(recordedAt))
                .param("correlation", UUID.fromString(entry.correlationId()))
                .param("details", json.writeValueAsString(entry.details()))
                .update() == 1;
    }

    @Override
    public AuditPage list(WorkspaceId workspaceId, AuditFilter filter, PageRequest page) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = where(workspaceId, filter, params);
        long total = jdbc.sql("SELECT count(*) FROM governance_audit_log WHERE " + where)
                .params(params).query(Long.class).single();
        long next = jdbc.sql("SELECT COALESCE(max(audit_id), :after) FROM governance_audit_log WHERE " + where)
                .params(params).param("after", filter.afterSequence()).query(Long.class).single();
        List<AuditEntry> items = jdbc.sql("""
                SELECT audit_id, event_id, workspace_id, actor_type, actor_account_id, action, resource_type,
                       resource_id, occurred_at, correlation_id, details::text AS details
                FROM governance_audit_log WHERE %s
                ORDER BY audit_id DESC LIMIT :limit OFFSET :offset
                """.formatted(where))
                .params(params).param("limit", page.size()).param("offset", page.offset())
                .query(this::entry).list();
        Page<AuditEntry> found = Page.of(items, page, total);
        return new AuditPage(found.items(), found.page(), next);
    }

    /* Every value is a bound parameter; only fixed column conditions are joined. */
    private static String where(WorkspaceId workspaceId, AuditFilter filter, Map<String, Object> params) {
        List<String> conditions = new ArrayList<>();
        if (workspaceId == null) {
            conditions.add("workspace_id IS NULL");
        } else {
            conditions.add("workspace_id = :workspace");
            params.put("workspace", workspaceId.value());
        }
        conditions.add("audit_id > :afterSequence");
        params.put("afterSequence", filter.afterSequence());
        if (filter.actor() != null) {
            conditions.add("actor_account_id = :actor");
            params.put("actor", filter.actor().value());
        }
        if (filter.action() != null) {
            conditions.add("action = :action");
            params.put("action", filter.action());
        }
        if (filter.resourceType() != null) {
            conditions.add("resource_type = :resourceType");
            params.put("resourceType", filter.resourceType());
        }
        if (filter.resourceId() != null) {
            conditions.add("resource_id = :resourceId");
            params.put("resourceId", filter.resourceId());
        }
        if (filter.from() != null) {
            conditions.add("occurred_at >= :from");
            params.put("from", Timestamp.from(filter.from()));
        }
        if (filter.to() != null) {
            conditions.add("occurred_at < :to");
            params.put("to", Timestamp.from(filter.to()));
        }
        return String.join(" AND ", conditions);
    }

    private AuditEntry entry(ResultSet rs, int row) throws SQLException {
        UUID workspace = rs.getObject("workspace_id", UUID.class);
        UUID actor = rs.getObject("actor_account_id", UUID.class);
        return new AuditEntry(rs.getLong("audit_id"), new EventId(rs.getObject("event_id", UUID.class)),
                workspace == null ? null : new WorkspaceId(workspace), rs.getString("actor_type"),
                actor == null ? null : new AccountId(actor), rs.getString("action"), rs.getString("resource_type"),
                rs.getString("resource_id"), rs.getTimestamp("occurred_at").toInstant(),
                rs.getObject("correlation_id", UUID.class).toString(),
                json.readValue(rs.getString("details"), DETAILS));
    }
}
