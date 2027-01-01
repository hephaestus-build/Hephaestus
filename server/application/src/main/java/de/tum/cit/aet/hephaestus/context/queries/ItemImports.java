package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Native data and selection change together under the provider's write fence. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ItemImports {
    private final JdbcClient jdbc;
    private final ItemEventService events;

    public void words(ItemRef item, String text) {
        jdbc.sql("""
                WITH projection AS MATERIALIZED (SELECT public.item_words(nullif(?, '')) AS terms)
                UPDATE item_connection SET words = projection.terms FROM projection
                WHERE workspace_id=? AND connection_id=? AND item_id=?
                  AND words IS DISTINCT FROM projection.terms
                """)
                .param(text)
                .param(item.workspaceId())
                .param(item.connectionId())
                .param(item.itemId())
                .update();
    }

    /** Include the native parent's key in nativeId for IDs local to their parent. */
    public ItemRef supply(
            WorkspaceConnectionRef source,
            ConnectionVersion version,
            ItemKind kind,
            String nativeId,
            @Nullable Long parentItemId) {
        long workspace = source.workspaceId();
        long connection = source.connectionId();
        String tool = source.kind().name();
        if (nativeId.isBlank() || !tool.equals(kind.sourceTool()))
            throw new IllegalArgumentException("Invalid native item");
        long server = jdbc.sql("""
                SELECT server_id FROM connection
                WHERE workspace_id=? AND id=? AND kind=? AND state='ACTIVE' AND server_id IS NOT NULL
                  AND lifecycle_generation=? AND credentials_generation=? FOR SHARE
                """)
                .params(workspace, connection, tool, version.lifecycle(), version.credential())
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new IllegalStateException("Connection changed"));
        if (parentItemId != null) {
            if (jdbc.sql("""
                    SELECT item_id FROM item_connection
                    WHERE workspace_id=? AND connection_id=? AND item_id=? FOR KEY SHARE
                    """)
                    .params(workspace, connection, parentItemId)
                    .query(Long.class)
                    .optional()
                    .isEmpty()) throw new IllegalStateException("Parent not selected");
        }
        // A separate statement sees a concurrent insertion after ON CONFLICT waits for its commit.
        jdbc.sql("""
                INSERT INTO item(workspace_id,server_id,source_tool,kind,native_id,created_at)
                VALUES (?,?,?,?,?,statement_timestamp())
                ON CONFLICT (workspace_id,server_id,source_tool,kind,native_id) DO NOTHING
                """).params(workspace, server, tool, kind.value(), nativeId).update();
        long item = jdbc.sql("""
                SELECT id FROM item WHERE workspace_id=? AND server_id=? AND source_tool=? AND kind=? AND native_id=?
                FOR UPDATE
                """)
                .params(workspace, server, tool, kind.value(), nativeId)
                .query(Long.class)
                .single();
        if (parentItemId != null && item == parentItemId)
            throw new IllegalArgumentException("An item cannot own itself");
        int inserted = jdbc.sql("""
                INSERT INTO item_connection(workspace_id,connection_id,item_id,server_id,source_tool,parent_item_id)
                VALUES (?,?,?,?,?,?) ON CONFLICT (workspace_id,connection_id,item_id) DO NOTHING
                """)
                .params(workspace, connection, item, server, tool)
                .param(parentItemId)
                .update();
        if (inserted == 0) {
            boolean sameParent = jdbc.sql("""
                    SELECT parent_item_id IS NOT DISTINCT FROM CAST(? AS bigint) FROM item_connection
                    WHERE workspace_id=? AND connection_id=? AND item_id=?
                    """)
                    .param(parentItemId)
                    .params(workspace, connection, item)
                    .query(Boolean.class)
                    .single();
            if (!sameParent) throw new IllegalStateException("Withdraw the old copy before moving the item");
        } else {
            // The first selection chooses the root. A second copy can never take over a pin.
            jdbc.sql("""
                    UPDATE item i SET removed_at=NULL,
                        acting_connection_id=CASE
                            WHEN CAST(? AS bigint) IS NULL AND NOT EXISTS (
                                SELECT FROM item_connection other WHERE other.workspace_id=i.workspace_id
                                   AND other.item_id=i.id AND other.connection_id<>?)
                            OR EXISTS (SELECT FROM item parent WHERE parent.workspace_id=i.workspace_id
                                   AND parent.id=? AND parent.acting_connection_id=?)
                            THEN ? ELSE i.acting_connection_id END
                    WHERE i.workspace_id=? AND i.id=?
                    """)
                    .param(parentItemId)
                    .param(connection)
                    .param(parentItemId)
                    .params(connection, connection, workspace, item)
                    .update();
        }
        return new ItemRef(workspace, item, kind, connection);
    }

    /** Removal of a selection deletes its native rows, descendants and pending work by foreign key. */
    public boolean withdraw(WorkspaceConnectionRef source, long itemId) {
        long workspace = source.workspaceId();
        long connection = source.connectionId();
        // Exclude suppliers while collecting the descendants that can lose their last copy.
        if (jdbc.sql("SELECT id FROM connection WHERE workspace_id=? AND id=? AND kind=? FOR UPDATE")
                .params(workspace, connection, source.kind().name())
                .query(Long.class)
                .optional()
                .isEmpty()) return false;
        var ids = jdbc.sql("""
                WITH RECURSIVE selected(item_id) AS (
                    SELECT item_id FROM item_connection WHERE workspace_id=? AND connection_id=? AND item_id=?
                    UNION ALL
                    SELECT c.item_id FROM item_connection c JOIN selected s ON c.parent_item_id=s.item_id
                    WHERE c.workspace_id=? AND c.connection_id=?
                )
                SELECT i.id FROM item i JOIN selected s ON i.id=s.item_id
                WHERE i.workspace_id=? ORDER BY i.id FOR UPDATE OF i
                """)
                .params(workspace, connection, itemId, workspace, connection, workspace)
                .query((row, index) -> row.getLong(1))
                .list();
        return withdrawSelected(workspace, connection, itemId, ids);
    }

    /** The caller holds the channel against ingestion. A Slack thread has no descendants, so locking
     * the connection after the channel would only make the eraser wait for a sweep that needs the channel. */
    public void withdrawSlackThread(long workspace, long connection, long itemId) {
        var ids = jdbc.sql("""
                SELECT i.id FROM item i JOIN item_connection c ON c.workspace_id=i.workspace_id AND c.item_id=i.id
                WHERE i.workspace_id=? AND c.connection_id=? AND i.id=? AND i.source_tool='SLACK'
                FOR UPDATE OF i
                """)
                .params(workspace, connection, itemId)
                .query((row, index) -> row.getLong(1))
                .list();
        withdrawSelected(workspace, connection, itemId, ids);
    }

    private boolean withdrawSelected(long workspace, long connection, long itemId, List<Long> ids) {
        if (ids.isEmpty()) return false;
        jdbc.sql("DELETE FROM item_connection WHERE workspace_id=? AND connection_id=? AND item_id=?")
                .params(workspace, connection, itemId)
                .update();
        var removed = jdbc.sql("""
                WITH withdrawn AS (
                    UPDATE item i SET acting_connection_id=NULLIF(i.acting_connection_id,?),
                        removed_at=CASE WHEN NOT EXISTS (
                            SELECT FROM item_connection c WHERE c.workspace_id=i.workspace_id AND c.item_id=i.id)
                            THEN statement_timestamp() END
                    WHERE i.workspace_id=? AND i.id=ANY(CAST(? AS bigint[]))
                    RETURNING i.id, i.removed_at
                )
                SELECT id FROM withdrawn WHERE removed_at IS NOT NULL ORDER BY id
                """)
                .params(connection, workspace, ids.toArray(Long[]::new))
                .query((row, index) -> row.getLong("id"))
                .list();
        for (long id : removed) events.forgetEvidence(workspace, id);
        return true;
    }
}
