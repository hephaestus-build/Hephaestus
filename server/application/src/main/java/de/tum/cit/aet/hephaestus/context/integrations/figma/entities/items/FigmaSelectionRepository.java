package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Saved;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaCatalog.File;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaNotice;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class FigmaSelectionRepository {
    private final JdbcClient jdbc;

    Map<UUID, String> selected(Receiver receiver) {
        var scopes = new LinkedHashMap<UUID, String>();
        jdbc.sql("SELECT id,scope FROM figma.selection WHERE workspace_id=? AND connection_id=? ORDER BY id")
                .params(receiver.workspaceId(), receiver.connectionId())
                .query((row, index) -> Map.entry(row.getObject(1, UUID.class), row.getString(2)))
                .list()
                .forEach(entry -> scopes.put(entry.getKey(), entry.getValue()));
        return scopes;
    }

    record Row(String selection, long revision, File file) {}

    List<Row> stored(Receiver receiver) {
        return jdbc.sql("""
                SELECT f.selection_id,f.revision,s.scope,i.native_id,f.name,f.editor_type,f.version,f.last_touched_at
                  FROM figma.file f
                  JOIN figma.selection s ON s.workspace_id=f.workspace_id AND s.connection_id=f.connection_id AND s.id=f.selection_id
                  JOIN item i ON i.workspace_id=f.workspace_id AND i.id=f.item_id
                 WHERE f.workspace_id=? AND f.connection_id=?
                """)
                .params(receiver.workspaceId(), receiver.connectionId())
                .query((row, index) -> new Row(
                        row.getString(1),
                        row.getLong(2),
                        new File(
                                row.getString(3),
                                row.getString(4),
                                row.getString(5),
                                row.getString(6),
                                row.getString(7),
                                row.getTimestamp(8).toInstant())))
                .list();
    }

    record Check(long item, Instant since, Instant start, String reported) {}

    Optional<Check> check(Receiver receiver, UUID selection, File file) {
        return jdbc.sql("""
                SELECT f.item_id,f.comments_checked_at,statement_timestamp(),f.reported_version
                FROM figma.file f JOIN item i ON i.workspace_id=f.workspace_id AND i.id=f.item_id
                JOIN active_connection c ON c.workspace_id=f.workspace_id AND c.connection_id=f.connection_id
                    AND c.kind='FIGMA' AND i.server_id=c.server_id AND i.source_tool=c.kind AND i.kind='figma.file'
                JOIN figma.selection s ON s.workspace_id=f.workspace_id AND s.connection_id=f.connection_id AND s.id=f.selection_id
                WHERE f.workspace_id=? AND f.connection_id=? AND f.selection_id=? AND f.version=? AND i.native_id=? AND s.workspace_visible
                """)
                .params(receiver.workspaceId(), receiver.connectionId(), selection, file.version(), file.key())
                .query((row, index) -> new Check(
                        row.getLong(1),
                        row.getTimestamp(2).toInstant(),
                        row.getTimestamp(3).toInstant(),
                        row.getString(4)))
                .optional();
    }

    void checked(Receiver receiver, UUID selection, Check window) {
        jdbc.sql("""
                UPDATE figma.file SET comments_checked_at=?
                WHERE workspace_id=? AND connection_id=? AND selection_id=? AND item_id=? AND comments_checked_at=?
                """)
                .params(
                        Timestamp.from(window.start()),
                        receiver.workspaceId(),
                        receiver.connectionId(),
                        selection,
                        window.item(),
                        Timestamp.from(window.since()))
                .update();
    }

    boolean selected(long workspace, long connection, UUID selection, File file) {
        return jdbc.sql(
                        "SELECT id FROM figma.selection WHERE workspace_id=? AND connection_id=? AND id=? AND scope=? FOR SHARE")
                .params(workspace, connection, selection, file.scope())
                .query(UUID.class)
                .optional()
                .isPresent();
    }

    Optional<Saved> store(long workspace, long connection, long item, UUID selection, File file) {
        int changed = jdbc.sql("""
                INSERT INTO figma.file AS f(workspace_id,connection_id,item_id,selection_id,name,editor_type,version,last_touched_at,revision,comments_checked_at,reported_version)
                VALUES (?,?,?,?,?,?,?,?,1,statement_timestamp(),?)
                ON CONFLICT (workspace_id,connection_id,item_id) DO UPDATE
                   SET name=excluded.name,editor_type=excluded.editor_type,version=excluded.version,
                       version_author_subject=CASE WHEN f.version=excluded.version THEN f.version_author_subject END,
                       last_touched_at=excluded.last_touched_at,revision=f.revision+1
                 WHERE f.selection_id=excluded.selection_id AND f.last_touched_at<=excluded.last_touched_at
                   AND (f.name,f.editor_type,f.version,f.last_touched_at)
                       IS DISTINCT FROM (excluded.name,excluded.editor_type,excluded.version,excluded.last_touched_at)
                """)
                .params(
                        workspace,
                        connection,
                        item,
                        selection,
                        file.name(),
                        file.editor(),
                        file.version(),
                        Timestamp.from(file.touched()),
                        file.version())
                .update();
        if (changed > 0) return Optional.of(Saved.STORED);
        var current = jdbc.sql(
                        "SELECT selection_id,version FROM figma.file WHERE workspace_id=? AND connection_id=? AND item_id=?")
                .params(workspace, connection, item)
                .query((row, index) -> Map.entry(row.getObject(1, UUID.class), row.getString(2)))
                .single();
        if (!current.getKey().equals(selection)) return Optional.empty();
        return Optional.of(file.version().equals(current.getValue()) ? Saved.UNCHANGED : Saved.STALE);
    }

    Optional<Long> removal(WorkspaceConnectionRef source, UUID selection, SyncRun.ConfirmedRemoval removal) {
        return jdbc.sql("""
                SELECT f.item_id FROM figma.file f JOIN item i ON i.workspace_id=f.workspace_id AND i.id=f.item_id
                JOIN active_connection c ON c.workspace_id=f.workspace_id AND c.connection_id=f.connection_id
                    AND c.kind='FIGMA' AND i.server_id=c.server_id AND i.source_tool=c.kind AND i.kind='figma.file'
                JOIN figma.selection s ON s.workspace_id=f.workspace_id AND s.connection_id=f.connection_id AND s.id=f.selection_id
                WHERE f.workspace_id=? AND f.connection_id=? AND f.selection_id=? AND f.revision=?
                  AND s.scope || '/' || i.native_id=? FOR UPDATE OF f
                """)
                .params(source.workspaceId(), source.connectionId(), selection, removal.revision(), removal.id())
                .query(Long.class)
                .optional();
    }

    record Before(ConnectionVersion version, long item, long revision, boolean shared) {}

    Optional<Before> selected(Receiver receiver, FigmaNotice notice) {
        return jdbc.sql("""
                SELECT c.lifecycle_generation,c.credentials_generation,f.item_id,f.revision,s.workspace_visible
                FROM figma.selection s JOIN active_connection c ON c.workspace_id=s.workspace_id AND c.connection_id=s.connection_id
                LEFT JOIN figma.file f ON f.workspace_id=s.workspace_id AND f.connection_id=s.connection_id
                    AND f.selection_id=s.id AND f.item_id IN
                       (SELECT id FROM item WHERE workspace_id=s.workspace_id AND server_id=c.server_id AND kind='figma.file' AND native_id=?)
                WHERE s.workspace_id=? AND s.connection_id=? AND s.id=? AND s.scope=? AND c.kind='FIGMA'
                """)
                .params(
                        notice.file(),
                        receiver.workspaceId(),
                        receiver.connectionId(),
                        notice.selection(),
                        notice.scope())
                .query((row, index) -> new Before(
                        new ConnectionVersion(row.getLong(1), row.getLong(2)),
                        row.getLong(3),
                        row.getLong(4),
                        row.getBoolean(5)))
                .optional();
    }

    int report(Receiver receiver, FigmaNotice notice, long item, String version, String author) {
        return jdbc.sql("""
                        UPDATE figma.file SET reported_version=version,version_author_subject=?
                        WHERE workspace_id=? AND connection_id=? AND selection_id=? AND item_id=? AND version=? AND reported_version<>version
                        """)
                .params(author, receiver.workspaceId(), receiver.connectionId(), notice.selection(), item, version)
                .update();
    }

    List<Long> files(WorkspaceConnectionRef ref) {
        return jdbc.sql(
                        "SELECT item_id FROM figma.file WHERE workspace_id=? AND connection_id=? ORDER BY item_id FOR UPDATE")
                .params(ref.workspaceId(), ref.connectionId())
                .query((row, index) -> row.getLong("item_id"))
                .list();
    }

    void hold(WorkspaceConnectionRef ref) {
        jdbc.sql("SELECT id FROM figma.selection WHERE workspace_id=? AND connection_id=? ORDER BY id FOR UPDATE")
                .params(ref.workspaceId(), ref.connectionId())
                .query(UUID.class)
                .list();
    }

    void erase(WorkspaceConnectionRef ref) {
        jdbc.sql("DELETE FROM figma.member_grant WHERE workspace_id=? AND connection_id=?")
                .params(ref.workspaceId(), ref.connectionId())
                .update();
        jdbc.sql("DELETE FROM figma.selection WHERE workspace_id=? AND connection_id=?")
                .params(ref.workspaceId(), ref.connectionId())
                .update();
    }

    record Selection(UUID id, String scope, boolean workspaceVisible, String name) {}

    record Included(Selection selection, int files, Instant syncedAt) {}

    List<Included> list(long workspace, long connectionId) {
        return jdbc.sql("""
                SELECT s.id,s.scope,s.workspace_visible,s.name,s.synced_at,count(f.item_id)
                FROM figma.selection s
                LEFT JOIN figma.file f ON f.workspace_id=s.workspace_id AND f.connection_id=s.connection_id AND f.selection_id=s.id
                WHERE s.workspace_id=? AND s.connection_id=?
                GROUP BY s.id ORDER BY s.name,s.scope
                """)
                .params(workspace, connectionId)
                .query((row, index) -> new Included(
                        new Selection(
                                row.getObject(1, UUID.class), row.getString(2), row.getBoolean(3), row.getString(4)),
                        row.getInt(6),
                        row.getTimestamp(5).toInstant()))
                .list();
    }

    ConnectionVersion version(long workspace, long connectionId) {
        return jdbc.sql(
                        "SELECT lifecycle_generation,credentials_generation FROM active_connection WHERE workspace_id=? AND connection_id=? AND kind='FIGMA'")
                .params(workspace, connectionId)
                .query((row, index) -> new ConnectionVersion(row.getLong(1), row.getLong(2)))
                .optional()
                .orElseThrow(() -> new EntityNotFoundException("Figma connection", connectionId));
    }

    int insert(WorkspaceConnectionRef source, Selection selection) {
        return jdbc.sql("""
                    INSERT INTO figma.selection(workspace_id,connection_id,id,scope,workspace_visible,name,synced_at)
                    VALUES (?,?,?,?,?,?,statement_timestamp()) ON CONFLICT DO NOTHING
                    """)
                .params(
                        source.workspaceId(),
                        source.connectionId(),
                        selection.id(),
                        selection.scope(),
                        selection.workspaceVisible(),
                        selection.name())
                .update();
    }

    /** A selection that Figma no longer has keeps its last name, so that a person can recognize and remove it. */
    void synced(Receiver receiver, UUID selection, Optional<String> name) {
        jdbc.sql("""
                UPDATE figma.selection SET synced_at=statement_timestamp(),name=COALESCE(CAST(? AS text),name)
                WHERE workspace_id=? AND connection_id=? AND id=?
                """)
                .param(name.orElse(null))
                .param(receiver.workspaceId())
                .param(receiver.connectionId())
                .param(selection)
                .update();
    }

    List<Long> files(long workspace, long connectionId, UUID selection) {
        return jdbc.sql(
                        "SELECT item_id FROM figma.file WHERE workspace_id=? AND connection_id=? AND selection_id=? ORDER BY item_id")
                .params(workspace, connectionId, selection)
                .query((row, index) -> row.getLong("item_id"))
                .list();
    }

    void remove(long workspace, long connectionId, UUID selection) {
        jdbc.sql("DELETE FROM figma.selection WHERE workspace_id=? AND connection_id=? AND id=?")
                .params(workspace, connectionId, selection)
                .update();
    }
}
