package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The native row and its import change in the same transaction, under the provider's write fence. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ItemImports {
    private final JdbcClient jdbc;

    public record Imported(long workspaceId, long connectionId, long itemId, long importId) {
        public Imported {
            if (workspaceId <= 0 || connectionId <= 0 || itemId <= 0 || importId <= 0)
                throw new IllegalArgumentException("Invalid item import");
        }
    }

    /** The native key includes the parent's native key when the provider assigns IDs within a parent. */
    public Imported open(
            WorkspaceConnectionRef source, ConnectionVersion version, ItemKind kind, String nativeId, @Nullable Imported parent) {
        long workspace = source.workspaceId();
        long connection = source.connectionId();
        String tool = source.kind().name();
        boolean matches = switch (kind.value()) {
            case ItemKind.DOCUMENT -> tool.equals("OUTLINE");
            case "chat.thread" -> tool.equals("SLACK");
            default -> !kind.isCapturedWork() && kind.value().startsWith(source.kind().path() + ".");
        };
        if (nativeId.isBlank() || !matches)
            throw new IllegalArgumentException("Invalid native item");
        long server = jdbc.sql("""
                SELECT server_id FROM connection
                WHERE workspace_id=? AND id=? AND kind=? AND state='ACTIVE' AND server_id IS NOT NULL
                  AND lifecycle_generation=? AND credentials_generation=? FOR SHARE
                """)
                .params(workspace, connection, tool, version.lifecycle(), version.credential())
                .query(Long.class).optional().orElseThrow(() -> new IllegalStateException("Connection changed"));
        if (parent != null) {
            if (parent.workspaceId() != workspace || parent.connectionId() != connection)
                throw new IllegalArgumentException("Parent belongs to another import");
            jdbc.sql("""
                    SELECT id FROM item_connection WHERE workspace_id=? AND connection_id=?
                      AND item_id=? AND id=? AND ended_at IS NULL FOR SHARE
                    """)
                    .params(workspace, connection, parent.itemId(), parent.importId())
                    .query(Long.class).optional().orElseThrow(() -> new IllegalStateException("Parent import ended"));
        }

        // A separate statement sees a concurrent insertion after ON CONFLICT waits for its commit.
        jdbc.sql("""
                INSERT INTO item(workspace_id,server_id,source_tool,kind,native_id,created_at)
                VALUES (?,?,?,?,?,statement_timestamp())
                ON CONFLICT (workspace_id,server_id,source_tool,kind,native_id) DO NOTHING
                """)
                .params(workspace, server, tool, kind.value(), nativeId).update();
        long item = jdbc.sql("""
                SELECT id FROM item WHERE workspace_id=? AND server_id=? AND source_tool=? AND kind=? AND native_id=?
                FOR UPDATE
                """)
                .params(workspace, server, tool, kind.value(), nativeId).query(Long.class).single();
        if (parent != null && item == parent.itemId()) throw new IllegalArgumentException("An item cannot own itself");
        Long parentId = parent == null ? null : parent.importId();
        var current = jdbc.sql("""
                SELECT id, parent_import_id FROM item_connection
                WHERE workspace_id=? AND connection_id=? AND item_id=? AND ended_at IS NULL
                """)
                .params(workspace, connection, item)
                .query((row, index) -> {
                    if (!Objects.equals(parentId, row.getObject(2, Long.class)))
                        throw new IllegalStateException("End the old import before moving the item");
                    return new Imported(workspace, connection, item, row.getLong(1));
                }).optional();
        if (current.isPresent()) return current.get();

        long id = jdbc.sql("""
                INSERT INTO item_connection(workspace_id,connection_id,item_id,server_id,source_tool,parent_import_id,started_at)
                VALUES (?,?,?,?,?,?,statement_timestamp()) RETURNING id
                """)
                .params(workspace, connection, item, server, tool, parentId).query(Long.class).single();
        jdbc.sql("UPDATE item SET removed_at=NULL WHERE workspace_id=? AND id=? AND removed_at IS NOT NULL")
                .params(workspace, item).update();
        return new Imported(workspace, connection, item, id);
    }

    /** Check the identity of a pin. The provider separately checks its reader and the requested part. */
    public Optional<ItemRef> resolve(Imported pin) {
        return jdbc.sql("""
                SELECT i.kind,i.source_tool,p.item_id
                FROM item_connection c
                JOIN item i ON (i.workspace_id,i.id)=(c.workspace_id,c.item_id)
                JOIN connection source ON (source.workspace_id,source.id)=(c.workspace_id,c.connection_id)
                LEFT JOIN item_connection p ON (p.workspace_id,p.connection_id,p.id)=
                    (c.workspace_id,c.connection_id,c.parent_import_id)
                WHERE c.workspace_id=? AND c.connection_id=? AND c.item_id=? AND c.id=?
                    AND c.ended_at IS NULL AND i.removed_at IS NULL AND source.state='ACTIVE'
                    AND (c.parent_import_id IS NULL OR (p.id IS NOT NULL AND p.ended_at IS NULL))
                """)
                .params(pin.workspaceId(), pin.connectionId(), pin.itemId(), pin.importId())
                .query((row, index) -> new ItemRef(pin.workspaceId(), pin.itemId(), new ItemKind(row.getString(1)),
                        row.getString(2), row.getObject(3, Long.class), pin.connectionId(), pin.importId(), null))
                .optional();
    }

    /** Close children first. A late withdrawal cannot close a subsequent import on the same connection. */
    public boolean end(Imported imported) {
        long workspace = imported.workspaceId();
        long connection = imported.connectionId();
        long item = imported.itemId();
        if (jdbc.sql("SELECT id FROM item WHERE workspace_id=? AND id=? FOR UPDATE")
                .params(workspace, item).query(Long.class).optional().isEmpty()) return false;
        int changed = jdbc.sql("""
                UPDATE item_connection SET ended_at=statement_timestamp()
                WHERE workspace_id=? AND connection_id=? AND item_id=? AND id=? AND ended_at IS NULL
                """)
                .params(workspace, connection, item, imported.importId()).update();
        if (changed == 0) return false;
        if (jdbc.sql("""
                SELECT EXISTS(SELECT FROM item_connection WHERE workspace_id=? AND connection_id=?
                    AND parent_import_id=? AND ended_at IS NULL)
                """)
                .params(workspace, connection, imported.importId()).query(Boolean.class).single())
            throw new IllegalStateException("The import has active children");
        jdbc.sql("""
                UPDATE item SET removed_at=statement_timestamp()
                WHERE workspace_id=? AND id=? AND NOT EXISTS (
                    SELECT FROM item_connection WHERE workspace_id=? AND item_id=? AND ended_at IS NULL)
                """)
                .params(workspace, item, workspace, item).update();
        return true;
    }
}
