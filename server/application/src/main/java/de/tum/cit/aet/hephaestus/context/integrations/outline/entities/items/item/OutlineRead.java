package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.Snapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineConversation;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineParts.Scope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
record OutlineRead(OutlineConversation conversation, OutlineParts documents, DocumentItemSource pins)
        implements WorkRead<Scope> {
    @Override
    public DocumentItemSource permissions() {
        return pins;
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
        return OutlineLinks.parse(link).map(doc -> new ItemContent.Destination(doc.slug(), doc.part(), doc.version()));
    }

    @Override
    public List<URI> references(URI origin, URI source, String text) {
        return OutlineLinks.links(origin, text);
    }

    @Override
    public Optional<Address> parse(ItemAccess<Scope> access, URI origin, URI link) {
        return OutlineLinks.parse(link).flatMap(destination -> documents.parse(access, destination));
    }

    @Override
    public URI link(ItemAccess<Scope> access, URI origin, Address target) {
        return OutlineLinks.link(origin, documents.slug(access, target).orElseThrow(SecurityException::new), target);
    }
}
