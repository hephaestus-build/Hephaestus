package de.tum.cit.aet.hephaestus.work.integrations.figma;

import static de.tum.cit.aet.hephaestus.work.integrations.figma.FigmaFileContent.required;
import static de.tum.cit.aet.hephaestus.work.integrations.figma.FigmaFileContent.text;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.inbox.IntegrationEvents;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Actor;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaApi;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaCatalog.File;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaNotice;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemImports;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnServerRole
final class FigmaEvents implements EventHandler {
    private final IntegrationEvents<FigmaEvent> events;
    private final FigmaSync sync;
    private final JdbcClient jdbc;
    private final ConnectionClients clients;
    private final ItemImports imports;
    private final TransactionTemplate transactions;

    FigmaEvents(
            Integration<File, List<File>, FigmaEvent, FigmaFiles.Access> integration,
            TransactionTemplate transactions,
            EventRouter.Routing routing,
            FigmaSync sync,
            JdbcClient jdbc,
            ConnectionClients clients,
            ItemImports imports) {
        this.events = new IntegrationEvents<>(
                integration,
                event -> new FigmaEvent((FigmaNotice) Objects.requireNonNull(event.connection()), List.of()),
                transactions,
                routing);
        this.sync = sync;
        this.jdbc = jdbc;
        this.clients = clients;
        this.imports = imports;
        this.transactions = transactions;
    }

    @Override
    public String tool() {
        return IntegrationKind.FIGMA.path();
    }

    @Override
    public Answer handle(Event event, EventSteps steps) {
        return events.handle(this, event, steps, this::refresh);
    }

    @Override
    public String eventName() {
        return "file";
    }

    private record Before(ConnectionVersion version, long item, long revision, boolean shared) {}

    private Optional<Before> selected(Receiver receiver, FigmaNotice notice) {
        return Objects.requireNonNull(transactions.execute(status -> jdbc.sql("""
                SELECT c.lifecycle_generation,c.credentials_generation,f.item_id,f.revision,s.workspace_visible
                FROM figma.selection s JOIN connection c ON c.workspace_id=s.workspace_id AND c.id=s.connection_id
                LEFT JOIN figma.file f ON f.workspace_id=s.workspace_id AND f.connection_id=s.connection_id
                    AND f.selection_id=s.id AND f.item_id IN
                       (SELECT id FROM item WHERE workspace_id=s.workspace_id AND server_id=c.server_id AND kind='figma.file' AND native_id=?)
                WHERE s.workspace_id=? AND s.connection_id=? AND s.id=? AND s.scope=? AND c.kind='FIGMA' AND c.state='ACTIVE'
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
                .optional()));
    }

    Optional<FigmaEvent> refresh(Receiver receiver, Event delivery, FigmaEvent payload, EventSteps steps) {
        var notice = payload.delivery();
        var before = selected(receiver, notice);
        if (before.isEmpty()) return Optional.empty();
        var binding = before.orElseThrow();
        var client = clients.open(receiver);
        var source = new WorkspaceConnectionRef(
                IntegrationKind.FIGMA,
                receiver.workspaceId(),
                client.principal().team(),
                receiver.connectionId());
        var answer = client.send(FigmaApi.RECHECK, notice.scope() + "/" + notice.file());
        if (answer instanceof SyncRun.Gone<File>) {
            transactions.executeWithoutResult(status -> {
                if (binding.item() != 0
                        && steps.claim("withdraw")
                        && selected(receiver, notice).equals(before)) imports.withdraw(source, binding.item());
            });
            return Optional.empty();
        }
        if (!(answer instanceof SyncRun.Found<File> found)) throw new FigmaApi.Failure(FigmaApi.Reason.UNAVAILABLE);
        var file = found.value();
        transactions.executeWithoutResult(status -> {
            if (steps.claim("metadata")) sync.save(binding.version(), source, notice.selection(), file);
        });
        var after = selected(receiver, notice);
        if (after.isEmpty()
                || !after.orElseThrow().shared()
                || after.orElseThrow().item() == 0
                || !after.orElseThrow().version().equals(binding.version())) return Optional.empty();
        String item = Long.toString(after.orElseThrow().item());
        var version = Optional.of(file.version());
        if (notice.comment().isEmpty()) {
            if (notice.event().equals("FILE_DELETE")) return Optional.empty();
            var history = client.send(FigmaApi.VERSIONS, new FigmaApi.Versions(file.key(), Optional.empty()))
                    .path("versions");
            if (!history.isArray()) throw new FigmaApi.Failure(FigmaApi.Reason.UNAVAILABLE);
            var authors = history.valueStream()
                    .filter(entry -> file.version().equals(text(entry, "id")))
                    .map(entry -> text(entry.path("user"), "id"))
                    .filter(id -> !id.isBlank() && id.length() <= 255)
                    .distinct()
                    .toList();
            // Version history may lag metadata. Leave the revision outstanding for recovery.
            if (authors.size() != 1) return Optional.empty();
            String author = authors.getFirst();
            // FILE_UPDATE names no version. A delayed webhook and a sync can discover the same revision.
            String step = "version." + file.version();
            if (!Boolean.TRUE.equals(transactions.execute(status -> {
                if (steps.completed(step)) return true;
                int changed = jdbc.sql("""
                        UPDATE figma.file SET reported_version=version,version_author_subject=?
                        WHERE workspace_id=? AND connection_id=? AND selection_id=? AND item_id=? AND version=? AND reported_version<>version
                        """)
                        .params(
                                author,
                                receiver.workspaceId(),
                                receiver.connectionId(),
                                notice.selection(),
                                after.orElseThrow().item(),
                                file.version())
                        .update();
                return changed == 1 && steps.claim(step);
            }))) return Optional.empty();
            var update = new Observation(
                    Observation.Kind.VERSION,
                    item,
                    "file",
                    version.map(ProviderVersion::new),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    author.equals(client.principal().account()) ? Actor.SELF : Actor.PERSON,
                    Optional.of(author),
                    Optional.of(notice.at()),
                    Address.SHARED);
            return Optional.of(new FigmaEvent(notice, List.of(update)));
        }
        var comments = FigmaFileComments.read(client, file.key());
        var comment = comments.get(notice.comment().orElseThrow());
        if (comment.isEmpty()) return Optional.empty();
        var message = comment.orElseThrow();
        String subject = required(message.path("user"), "id");
        String parent = text(message, "parent_id");
        String thread = parent.isEmpty() ? required(message, "id") : parent;
        var root = comments.get(thread);
        if (root.isEmpty() || !text(root.orElseThrow(), "resolved_at").isEmpty()) return Optional.empty();
        String me = client.principal().account();
        var address = !parent.isEmpty() && me.equals(text(root.orElseThrow().path("user"), "id"))
                ? Address.REPLY_TO_US
                : Address.SHARED;
        var added = new Observation(
                Observation.Kind.MESSAGE_ADDED,
                item,
                "open",
                version.map(ProviderVersion::new),
                Optional.of(thread),
                notice.comment().map(MessageId::new),
                Optional.of(parent).filter(value -> !value.isEmpty()).map(MessageId::new),
                subject.equals(me) ? Actor.SELF : Actor.PERSON,
                Optional.of(subject),
                Optional.of(notice.at()),
                address,
                Optional.of(new ItemParts.Address(
                        FigmaSync.KIND,
                        item,
                        "comments",
                        notice.comment(),
                        Optional.of(comments.discussion(item, required(message, "id"))
                                .value()
                                .version()))));
        return Optional.of(new FigmaEvent(notice, List.of(added)));
    }
}
