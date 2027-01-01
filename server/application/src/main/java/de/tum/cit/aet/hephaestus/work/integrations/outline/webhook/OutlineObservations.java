package de.tum.cit.aet.hephaestus.work.integrations.outline.webhook;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineRequests;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineWebhookEvents;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineWebhookEvents.Payload;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Actor;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
class OutlineObservations {
    private final OutlineDocumentRepository documents;
    private final ConnectionClients clients;
    private final ItemReaders readers;

    Optional<Payload> refreshed(Access grant, JsonNode root) {
        var name = root.path("event").asString("");
        if (OutlineWebhookEvents.changesAccess(name)) return Optional.empty();
        var payload = root.path("payload");
        var model = payload.path("model");
        var comment = name.startsWith("comments.");
        if (!comment && !name.startsWith("documents.")) return Optional.empty();
        String id = payload.path("id").asString("");
        String document = comment ? model.path("documentId").asString("") : id;
        if (id.isBlank() || document.isBlank()) return Optional.empty();
        var observed = documents.observed(grant.workspaceId(), grant.connectionId(), document, id);
        if (observed.isEmpty()) return Optional.empty();
        var row = observed.get();
        var address = Address.SHARED;
        String subject = null;
        Optional<ItemParts.Address> message = Optional.empty();
        if (comment) {
            if (name.equals("comments.delete")) {
                if (row.commentAuthor() != null) return Optional.empty();
            } else {
                if (row.commentAuthor() == null
                        || !Objects.equals(
                                row.parent(), model.path("parentCommentId").asString(null))) return Optional.empty();
                var client = clients.open(new Receiver(grant.workspaceId(), grant.connectionId()));
                var current = client.send(OutlineRequests.COMMENT, UUID.fromString(id));
                if (current.isEmpty()
                        || !document.equals(current.get().documentId())
                        || !row.commentAuthor().equals(current.get().createdById())
                        || !Objects.equals(row.parent(), current.get().parentCommentId())
                        || !Objects.equals(row.body(), current.get().text())) return Optional.empty();
                message = message(grant, row.itemId(), id);
                if (message.isEmpty()
                        || !observed.equals(
                                documents.observed(grant.workspaceId(), grant.connectionId(), document, id)))
                    return Optional.empty();
                if (name.equals("comments.create")) {
                    subject = row.commentAuthor();
                    if (client.principal().account().equals(row.parentAuthor())) address = Address.REPLY_TO_US;
                    else if (current.get().mentioned()) address = Address.MENTION;
                }
            }
        } else {
            var revision = model.path("revision");
            if (!revision.isIntegralNumber() || !revision.canConvertToLong() || revision.longValue() != row.revision())
                return Optional.empty();
            if (name.equals("documents.update")
                    || name.equals("documents.publish")
                    || name.equals("documents.title_change")
                    || name.equals("documents.restore")
                    || name.equals("documents.unarchive")) subject = row.editor();
        }
        return Optional.of(new OutlineWebhookEvents.Delivery(
                root,
                row.itemId(),
                row.revision(),
                subject == null ? Actor.UNKNOWN : Actor.PERSON,
                Optional.ofNullable(subject),
                address,
                message));
    }

    /** A document revision can stay the same while somebody edits a comment. Pin the version the session can open. */
    private Optional<ItemParts.Address> message(Access grant, long itemId, String id) {
        var address = new ItemParts.Address(
                DocumentEvents.DOCUMENT.value(), Long.toString(itemId), "comments", Optional.of(id), Optional.empty());
        try {
            var destination = readers.shared(grant.workspaceId(), grant.connectionId(), address.kind(), address.item());
            if (destination.reader().open(address) instanceof ItemParts.Content content
                    && content.gap().isEmpty())
                return Optional.of(address.at(content.value().version()));
        } catch (SecurityException refused) {
            return Optional.empty();
        }
        return Optional.empty();
    }
}
