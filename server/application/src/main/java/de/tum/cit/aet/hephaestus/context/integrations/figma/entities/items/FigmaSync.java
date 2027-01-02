package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.IntegrationSync;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Saved;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemImports;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemText;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaCatalog.File;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaCatalog.Listing;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaRecovery;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaScopes;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaSelectionRepository.Included;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaSelectionRepository.Selection;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FigmaSync implements FigmaScopes, IntegrationSync<File, Listing> {
    private final FigmaSelectionRepository rows;
    private final ConnectionLocks locks;
    private final ItemImports imports;
    private final ItemText itemText;
    private final FigmaRecovery recovery;
    private final TransactionTemplate transactions;
    static final String KIND = "figma.file";

    @Override
    public String schedule() {
        return "0 0 */6 * * *";
    }

    @Override
    @Transactional(readOnly = true)
    public SyncRun.Coverage<File, Listing> coverage(Receiver receiver, String kind) {
        if (!KIND.equals(kind)) throw new IllegalArgumentException();
        var lists = new LinkedHashMap<SyncRun.ListKey, Requests.Read<SyncRun.FullPageRequest, SyncRun.Page<Listing>>>();
        rows.selected(receiver)
                .forEach((id, scope) -> lists.put(new SyncRun.ListKey(id.toString(), scope), FigmaApi.LIST));
        var before = new LinkedHashMap<String, SyncRun.Stored>();
        rows.stored(receiver)
                .forEach(row -> before.put(row.file().id(), new SyncRun.Stored(row.selection(), row.revision())));
        return new SyncRun.Coverage<>(
                before, lists, new SyncRun.Family<>(FigmaApi.RECHECK, File::id, f -> SyncRun.Disposition.KEEP));
    }

    @Transactional(readOnly = true)
    @Override
    public Map<UUID, String> selected(Receiver receiver) {
        return rows.selected(receiver);
    }

    @Override
    public void sync(SyncRun<File, Listing> run) {
        var principal = run.client().principal();
        if (!principal.integration().equals("figma")) throw new SecurityException("Wrong connection");
        if (run.handle().stopsHere()) return;
        run.handle().progress(null, null, SyncProgress.of(SyncPhase.CONNECTION, "Reading Figma files."));
        var source = new WorkspaceConnectionRef(
                IntegrationKind.FIGMA, principal.workspace(), principal.team(), principal.connection());
        var type = run.itemType(KIND);
        var selections = run.selections(KIND);
        var pages = new LinkedHashMap<SyncRun.ListKey, Listing>();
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
            for (var file : entry.getValue().files()) {
                if (run.handle().stopsHere()) return;
                if (run.write(file, value -> save(run.version(), source, id, value)) != Saved.STALE)
                    recover(run.client(), id, file);
            }
            transactions.executeWithoutResult(
                    status -> rows.synced(run.receiver(), id, entry.getValue().name()));
        }
    }

    private void recover(ConnectionClient client, UUID selection, File file) {
        var receiver = client.receiver();
        var subscription = recovery.subscription(receiver, selection, file.scope(), file.key());
        if (subscription.isEmpty()) return;
        var check = Objects.requireNonNull(transactions.execute(status -> rows.check(receiver, selection, file)));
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
        transactions.executeWithoutResult(status -> rows.checked(receiver, selection, window));
    }

    Saved save(ConnectionVersion version, WorkspaceConnectionRef source, UUID selection, File file) {
        long workspace = source.workspaceId();
        long connection = source.connectionId();
        if (!rows.selected(workspace, connection, selection, file)) return Saved.STALE;
        var item = imports.supply(source, version, new ItemKind(KIND), file.key(), null);
        var result = rows.store(workspace, connection, item.itemId(), selection, file)
                .orElseThrow(() ->
                        new InvalidInputException("This file is already included. Remove the other selection first."));
        if (result == Saved.STORED) {
            var self = new FigmaFileLink(file.key(), Optional.empty(), Optional.empty()).uri(file.editor());
            // The name and the folder are fields of the file. They are what find looks for.
            var words = FigmaFileRepository.folder(file.scope())
                    ? List.of(file.name(), file.scope().substring("folder:".length()))
                    : List.of(file.name());
            itemText.stored(item, file.version(), List.of(self), words);
        }
        return result;
    }

    private void withdraw(WorkspaceConnectionRef source, UUID selection, SyncRun.ConfirmedRemoval removal) {
        rows.removal(source, selection, removal).ifPresent(item -> imports.withdraw(source, item));
    }

    @Transactional(readOnly = true)
    public List<Included> list(long workspace, long connection) {
        return rows.list(workspace, connection);
    }

    @Transactional(readOnly = true)
    public ConnectionVersion version(long workspace, long connection) {
        return rows.version(workspace, connection);
    }

    @Transactional
    public void include(
            ConnectionVersion version, WorkspaceConnectionRef source, Selection selection, List<File> files) {
        if (rows.insert(source, selection) == 0) throw new InvalidInputException("This selection is already included.");
        for (var file : files) save(version, source, selection.id(), file);
    }

    @Transactional
    public void remove(long workspace, long connection, UUID selection) {
        if (locks.holdActive(workspace, IntegrationKind.FIGMA, connection).isEmpty())
            throw new EntityNotFoundException("Figma connection", connection);
        var source = new WorkspaceConnectionRef(IntegrationKind.FIGMA, workspace, null, connection);
        rows.files(workspace, connection, selection).forEach(item -> imports.withdraw(source, item));
        rows.remove(workspace, connection, selection);
    }
}
