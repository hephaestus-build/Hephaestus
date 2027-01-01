package de.tum.cit.aet.hephaestus.work.integrations.figma;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.connections.integrations.IntegrationSync;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncRun.Saved;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaApi;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaCatalog.File;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaRecovery;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaScopes;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemImports;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
class FigmaSync implements FigmaScopes, IntegrationSync<File, List<File>> {
    private final OwnerScope owners;
    private final JdbcClient jdbc;
    private final ItemImports imports;
    private final FigmaRecovery recovery;
    private final TransactionTemplate transactions;
    static final String KIND = "figma.file";

    @Override
    @Transactional(readOnly = true)
    public SyncRun.Coverage<File, List<File>> coverage(Receiver receiver, String kind) {
        if (!KIND.equals(kind)) throw new IllegalArgumentException();
        var lists =
                new LinkedHashMap<SyncRun.ListKey, Requests.Read<SyncRun.FullPageRequest, SyncRun.Page<List<File>>>>();
        selected(receiver).forEach((id, scope) -> lists.put(new SyncRun.ListKey(id.toString(), scope), FigmaApi.LIST));
        var before = new LinkedHashMap<String, SyncRun.Stored>();
        stored(receiver)
                .forEach(row -> before.put(row.file().id(), new SyncRun.Stored(row.selection(), row.revision())));
        return new SyncRun.Coverage<>(
                before, lists, new SyncRun.Family<>(FigmaApi.RECHECK, File::id, f -> SyncRun.Disposition.KEEP));
    }

    @Transactional(readOnly = true)
    @Override
    public Map<UUID, String> selected(Receiver receiver) {
        owners.keepWorkspaceJob(receiver.workspaceId());
        var scopes = new LinkedHashMap<UUID, String>();
        jdbc.sql("SELECT id,scope FROM figma.selection WHERE workspace_id=? AND connection_id=? ORDER BY id")
                .params(receiver.workspaceId(), receiver.connectionId())
                .query((row, index) -> Map.entry(row.getObject(1, UUID.class), row.getString(2)))
                .list()
                .forEach(entry -> scopes.put(entry.getKey(), entry.getValue()));
        return scopes;
    }

    private record Row(String selection, long revision, File file) {}

    private List<Row> stored(Receiver receiver) {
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

    @Override
    public void sync(SyncRun<File, List<File>> run) {
        var principal = run.client().principal();
        if (!principal.integration().equals("figma")) throw new SecurityException("Wrong connection");
        if (run.handle().stopsHere()) return;
        run.handle().progress(null, null, SyncProgress.of(SyncPhase.CONNECTION, "Reading Figma files."));
        var source = new WorkspaceConnectionRef(
                IntegrationKind.FIGMA, principal.workspace(), principal.team(), principal.connection());
        var type = run.itemType(KIND);
        var selections = run.selections(KIND);
        var pages = new LinkedHashMap<SyncRun.ListKey, List<File>>();
        for (var selection : selections) {
            if (run.handle().stopsHere()) return;
            pages.put(
                    selection,
                    type.listing(selection.container(), selection.list())
                            .fetchNextPage()
                            .content());
            run.handle()
                    .progress(
                            pages.size(),
                            selections.size(),
                            SyncProgress.of(SyncPhase.COLLECTIONS, "Reading Figma selections."));
        }
        for (var selection : selections) {
            var id = UUID.fromString(selection.container());
            for (var missing : type.missing(selection.container())) {
                if (run.handle().stopsHere()) return;
                var checked = missing.lookup();
                if (checked.reason().isPresent()) checked.remove(removal -> withdraw(source, id, removal));
                else checked.save(file -> save(run.version(), source, id, file));
            }
        }
        for (var entry : pages.entrySet()) {
            var id = UUID.fromString(entry.getKey().container());
            for (var file : entry.getValue()) {
                if (run.handle().stopsHere()) return;
                if (run.write(file, value -> save(run.version(), source, id, value)) != Saved.STALE)
                    recover(run.client(), id, file);
            }
        }
    }

    private record Check(long item, Instant since, Instant start, String reported) {}

    private void recover(ConnectionClient client, UUID selection, File file) {
        var receiver = client.receiver();
        var subscription = recovery.subscription(receiver, selection, file.scope(), file.key());
        if (subscription.isEmpty()) return;
        var check = Objects.requireNonNull(transactions.execute(status -> {
            owners.keepWorkspaceJob(receiver.workspaceId());
            return jdbc.sql("""
                SELECT f.item_id,f.comments_checked_at,statement_timestamp(),f.reported_version
                FROM figma.file f JOIN item i ON i.workspace_id=f.workspace_id AND i.id=f.item_id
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
        }));
        if (check.isEmpty()) return;
        var window = check.orElseThrow();
        var sink = subscription.orElseThrow();
        if (!window.reported().equals(file.version())) sink.version(file.version(), file.touched());
        var messages = FigmaFileComments.read(client, file.key());
        for (var message : messages.messages()) {
            var at = Instant.parse(FigmaFileContent.required(message, "created_at"));
            if (!at.isBefore(window.since()) && at.isBefore(window.start()))
                sink.comment(FigmaFileContent.required(message, "id"), at);
        }
        transactions.executeWithoutResult(status -> {
            owners.keepWorkspaceJob(receiver.workspaceId());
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
        });
    }

    Saved save(ConnectionVersion version, WorkspaceConnectionRef source, UUID selection, File file) {
        long workspace = source.workspaceId();
        owners.keepWorkspaceJob(workspace);
        long connection = source.connectionId();
        if (jdbc.sql(
                        "SELECT id FROM figma.selection WHERE workspace_id=? AND connection_id=? AND id=? AND scope=? FOR SHARE")
                .params(workspace, connection, selection, file.scope())
                .query(UUID.class)
                .optional()
                .isEmpty()) return Saved.STALE;
        var item = imports.supply(source, version, new ItemKind(KIND), file.key(), null);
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
                        item.itemId(),
                        selection,
                        file.name(),
                        file.editor(),
                        file.version(),
                        Timestamp.from(file.touched()),
                        file.version())
                .update();
        if (changed > 0) return Saved.STORED;
        var current = jdbc.sql(
                        "SELECT selection_id,version FROM figma.file WHERE workspace_id=? AND connection_id=? AND item_id=?")
                .params(workspace, connection, item.itemId())
                .query((row, index) -> Map.entry(row.getObject(1, UUID.class), row.getString(2)))
                .single();
        if (!current.getKey().equals(selection))
            throw new InvalidInputException("This file is already included. Remove the other selection first.");
        return file.version().equals(current.getValue()) ? Saved.UNCHANGED : Saved.STALE;
    }

    private void withdraw(WorkspaceConnectionRef source, UUID selection, SyncRun.ConfirmedRemoval removal) {
        owners.keepWorkspaceJob(source.workspaceId());
        jdbc.sql("""
                SELECT f.item_id FROM figma.file f JOIN item i ON i.workspace_id=f.workspace_id AND i.id=f.item_id
                JOIN figma.selection s ON s.workspace_id=f.workspace_id AND s.connection_id=f.connection_id AND s.id=f.selection_id
                WHERE f.workspace_id=? AND f.connection_id=? AND f.selection_id=? AND f.revision=?
                  AND s.scope || '/' || i.native_id=? FOR UPDATE OF f
                """)
                .params(source.workspaceId(), source.connectionId(), selection, removal.revision(), removal.id())
                .query(Long.class)
                .optional()
                .ifPresent(item -> imports.withdraw(source, item));
    }
}
