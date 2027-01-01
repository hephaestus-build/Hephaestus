package de.tum.cit.aet.hephaestus.work.integrations.outline.item;

import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Document;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Listing;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineWebhookEvents;
import de.tum.cit.aet.hephaestus.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent.Target;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads.Snapshot;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineActions;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineConversation;
import de.tum.cit.aet.hephaestus.work.integrations.outline.item.OutlineIntegration.Scope;
import de.tum.cit.aet.hephaestus.work.integrations.outline.sync.OutlineDocumentSyncService;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
class OutlineIntegration implements Integration.Connect, Integration.Read<Document, Listing, Scope> {
    private final Outline sources;
    private final OutlineDocumentSyncService sync;
    private final OutlineConversation conversation;
    private final OutlineParts documents;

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
        sync.syncWorkspace(grant, EventSteps.untracked());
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
