package de.tum.cit.aet.hephaestus.context.connections.connection.audit;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

/** Reads the stored audit of one connection. Production code never loads these rows as entities. */
public final class ConnectionAuditRows {
    private ConnectionAuditRows() {}

    public record Row(@Nullable String detail, @Nullable Long actorAccountId) {}

    public static List<Row> of(JdbcTemplate jdbc, long workspaceId, long connectionId, String eventType) {
        return jdbc.query(
                "SELECT detail, actor_account_id FROM connection_audit"
                        + " WHERE workspace_id = ? AND connection_id = ? AND event_type = ? ORDER BY occurred_at DESC",
                (row, index) -> new Row(row.getString("detail"), row.getObject("actor_account_id", Long.class)),
                workspaceId,
                connectionId,
                eventType);
    }
}
