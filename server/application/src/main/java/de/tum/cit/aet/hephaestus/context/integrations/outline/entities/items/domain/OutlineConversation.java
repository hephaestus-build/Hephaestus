package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain;

import static de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests.COMMENTS;
import static de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests.DOCUMENT;
import static de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests.USERS;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ReadClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Document;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class OutlineConversation {
    private final OutlineDocumentRepository documents;

    Optional<UUID> document(ReadClient client, String item) {
        var owner = client.principal();
        return documents
                .selectedDocument(owner.workspace(), owner.connection(), owner.server(), Long.parseLong(item))
                .map(UUID::fromString);
    }

    public Optional<State> current(ReadClient client, String item, Optional<String> thread) {
        var selected = document(client, item);
        if (selected.isEmpty()) return Optional.empty();
        UUID id = selected.get();
        Document document = client.send(DOCUMENT, id).orElse(null);
        if (document == null
                || document.collectionId() == null
                || document.number() == null
                || document.archivedAt() != null
                || document.deletedAt() != null
                || document.publishedAt() == null
                || !documents.matchesCurrent(
                        client.principal().workspace(),
                        client.principal().connection(),
                        id.toString(),
                        document.collectionId(),
                        document.number())) return Optional.empty();
        var users = client.send(USERS, id);
        if (users.isEmpty()) return Optional.empty();
        var audience = new CanonicalDigest().add(id.toString()).add(document.collectionId());
        users.stream().map(u -> u.id() + ":" + u.guest()).sorted().forEach(audience::add);
        var comments = client.send(COMMENTS, id);
        var root = comments.stream()
                .filter(c -> c.parent() == null && thread.filter(c.id()::equals).isPresent())
                .findFirst();
        if (thread.isPresent() && root.isEmpty()) return Optional.empty();
        var conversation = new CanonicalDigest();
        comments.stream()
                .filter(c -> thread.isEmpty()
                        || thread.get().equals(c.parent())
                        || thread.get().equals(c.id()))
                .sorted(Comparator.comparing(c -> c.id()))
                .forEach(c -> conversation
                        .add(c.id())
                        .add(c.author())
                        .add(c.updatedAt().toString())
                        .add(c.body())
                        .addNullable(c.anchor())
                        .addNullable(c.parent()));
        return Optional.of(new State(
                new ProviderVersion(document.number().toString()),
                audience.hex(),
                conversation.hex(),
                root.map(c -> c.resolvedAt() == null ? "open" : "resolved").orElse("document")));
    }
}
