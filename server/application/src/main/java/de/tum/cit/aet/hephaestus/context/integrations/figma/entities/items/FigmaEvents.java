package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import static de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileContent.required;
import static de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileContent.text;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Actor;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemImports;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaCatalog.File;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaCatalog.Listing;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaNotice;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaSelectionRepository.Before;
import de.tum.cit.aet.hephaestus.context.sync.inbox.IntegrationEvents;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnServerRole
final class FigmaEvents implements EventHandler {
    private final IntegrationEvents<FigmaEvent> events;
    private final FigmaSync sync;
    private final FigmaSelectionRepository rows;
    private final ConnectionClients clients;
    private final ItemImports imports;
    private final TransactionTemplate transactions;

    FigmaEvents(
            Integration<File, Listing, FigmaEvent, FigmaFileRepository.Access> integration,
            TransactionTemplate transactions,
            EventRouter.Routing routing,
            FigmaSync sync,
            FigmaSelectionRepository rows,
            ConnectionClients clients,
            ItemImports imports) {
        this.events = new IntegrationEvents<>(
                integration,
                event -> new FigmaEvent((FigmaNotice) Objects.requireNonNull(event.connection()), List.of()),
                transactions,
                routing,
                clients::open);
        this.sync = sync;
        this.rows = rows;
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

    private Optional<Before> selected(Receiver receiver, FigmaNotice notice) {
        return Objects.requireNonNull(transactions.execute(status -> rows.selected(receiver, notice)));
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
                int changed = rows.report(receiver, notice, after.orElseThrow().item(), file.version(), author);
                return changed == 1 && steps.claim(step);
            }))) return Optional.empty();
            var update = new Observation(
                    EventType.NEW_VERSION,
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
                EventType.COMMENT_ADDED,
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
                comments.parts(ItemParts.Address.item(FigmaSync.KIND, item)).parts().stream()
                        .filter(part -> part.partKey().equals(required(message, "id")))
                        .findFirst()
                        .map(part -> ItemParts.Address.item(FigmaSync.KIND, item)
                                .part(part.ref())
                                .at(part.version())));
        return Optional.of(new FigmaEvent(notice, List.of(added)));
    }
}
