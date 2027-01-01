package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Target;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.Snapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Document;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Listing;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookEvents;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineActions;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineConversation;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineIntegration.Scope;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineDocumentSyncService;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
class OutlineIntegration implements Integration.Connect, WorkRead<Document, Listing, Scope> {
    private final Outline sources;
    private final OutlineDocumentSyncService sync;
    private final OutlineConversation conversation;
    private final OutlineParts documents;
    private final OutlineCollectionRepository collections;

    @Value("${hephaestus.integration.outline.sync.cron}")
    private String cron;

    @Override
    public String schedule() {
        return cron;
    }

    @Override
    public boolean sourcesWait(Receiver receiver) {
        return collections.existsWaiting(receiver.workspaceId(), receiver.connectionId());
    }

    private final DocumentItemSource pins;

    @Override
    public DocumentItemSource pins() {
        return pins;
    }

    @Override
    public DocumentItemSource permissions() {
        return pins;
    }

    @Bean
    Integration<Document, Listing, OutlineWebhookEvents.Payload, Scope> outline(OutlineActions actions) {
        return new Integration<>(this, this, Scope::new, new OutlineWebhookEvents(), actions.declarations());
    }

    record Scope(AccessRule.Reader reader, AccessRule.Request request) implements AccessRule.AccessParameters {
        @Override
        public long workspaceId() {
            return reader.workspaceId();
        }

        @Override
        public long connectionId() {
            return reader.connectionId();
        }
    }

    @Override
    public String provider() {
        return "outline";
    }

    @Override
    public Integration.Server inspect(ConnectionClient client) {
        return client.send(OutlineRequests.AUTH, client.receiver());
    }

    @Override
    public Set<Read<?, ?>> reads() {
        return OutlineRequests.READS;
    }

    @Override
    public ItemParts<Scope> parts() {
        return documents;
    }

    @Override
    public Optional<Integration.State> current(ConnectionClient client, String item, Optional<String> thread) {
        return conversation.current(client, item, thread);
    }

    @Override
    public void sync(SyncRun<Document, Listing> run) {
        var receiver = run.receiver();
        var principal = run.client().principal();
        var grant = sources.access(receiver.workspaceId(), receiver.connectionId())
                .filter(g ->
                        provider().equals(principal.integration()) && g.teamId().equals(principal.team()))
                .filter(g -> g.grant().lifecycleGeneration() == run.version().lifecycle()
                        && g.grant().credentialGeneration() == run.version().credential())
                .filter(g -> sources.accepts(g, Outline.Check.CURRENT))
                .orElseThrow(SecurityException::new);
        var handle = run.handle();
        switch (run.pass()) {
            case WAITING -> sync.syncPendingCollections(grant, handle);
            // The first pass cannot infer deletion from a document that it has not listed yet.
            case FULL ->
                sync.syncWorkspace(
                        grant,
                        handle,
                        handle.firstRead() ? SyncJobType.INITIAL : SyncJobType.RECONCILIATION,
                        EventSteps.untracked());
            case BACKFILL -> throw new IllegalArgumentException("Outline has no backfill");
        }
        if (handle.isCancellationRequested()) handle.reportCancelled();
    }

    @Override
    public List<ItemContent> list(ItemAccess<Scope> access, int offset, int limit) {
        return documents.list(access, offset, limit);
    }

    @Override
    public long count(ItemAccess<Scope> access) {
        return documents.count(access);
    }

    @Override
    public Optional<ItemContent> get(ItemAccess<Scope> access, String id) {
        return documents.document(access, id);
    }

    @Override
    public Optional<ItemContent> evidence(ItemAccess<Scope> access, Snapshot snapshot) {
        return get(access, snapshot.item()).filter(value -> value.version().equals(snapshot.evidenceVersion()));
    }

    @Override
    public Optional<ItemContent.Destination> destination(URI origin, URI link) {
        return OutlineLinks.parse(link)
                .map(doc -> new ItemContent.Destination(
                        doc.slug(), doc.part(), doc.member(), Optional.empty(), Optional.empty()));
    }

    @Override
    public List<URI> references(URI origin, URI source, String text) {
        return OutlineLinks.references(origin, text).links();
    }

    @Override
    public Optional<Target> parse(ItemAccess<Scope> access, URI origin, URI link) {
        return OutlineLinks.parse(link).flatMap(destination -> documents.parse(access, destination));
    }

    @Override
    public URI link(ItemAccess<Scope> access, URI origin, Target target) {
        return OutlineLinks.link(
                origin, documents.slug(access, target.address()).orElseThrow(SecurityException::new), target.address());
    }

    @Override
    public Optional<String> locate(String place, ItemContent current) {
        return current.parts().stream()
                .map(ItemContent.Part::place)
                .filter(place::equals)
                .findFirst();
    }
}
