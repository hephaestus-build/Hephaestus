package de.tum.cit.aet.hephaestus.accounts.audit;

import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

/** Reads the stored configuration audit of one workspace, oldest first. */
public final class ConfigAuditRows {
    private ConfigAuditRows() {}

    public record Row(
            String entityId,
            String action,
            @Nullable String before,
            @Nullable String after,
            @Nullable Long actorAccountId) {}

    public static List<Row> of(JdbcTemplate jdbc, long workspaceId, String entityType) {
        return WorkspaceTestFixtures.readInWorkspace(
                jdbc,
                workspaceId,
                bound -> bound.query(
                        "SELECT entity_id, action, old_value, new_value, actor_account_id FROM config_audit_event"
                                + " WHERE workspace_id = ? AND entity_type = ? ORDER BY occurred_at, id",
                        (row, index) -> new Row(
                                row.getString("entity_id"),
                                row.getString("action"),
                                row.getString("old_value"),
                                row.getString("new_value"),
                                row.getObject("actor_account_id", Long.class)),
                        workspaceId,
                        entityType));
    }
}
