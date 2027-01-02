package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Actor;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;

public final class OutlineWebhookEvents implements Integration.Listen<OutlineWebhookEvents.Payload> {
    private static final List<String> DOCUMENTS = List.of(
            "documents.create",
            "documents.publish",
            "documents.unpublish",
            "documents.update",
            "documents.title_change",
            "documents.archive",
            "documents.unarchive",
            "documents.restore",
            "documents.delete",
            "documents.permanent_delete",
            "documents.move");
    private static final List<String> COLLECTIONS =
            List.of("collections.create", "collections.update", "collections.delete");
    private static final List<String> COMMENTS = List.of("comments.create", "comments.update", "comments.delete");

    // The payload id of a membership change can be the user or group, not the document.
    private static final List<String> ACCESS = List.of(
            "documents.add_user",
            "documents.remove_user",
            "documents.add_group",
            "documents.remove_group",
            "collections.add_user",
            "collections.remove_user",
            "collections.add_group",
            "collections.remove_group",
            "groups.update",
            "groups.delete",
            "groups.add_user",
            "groups.remove_user",
            "shares.create",
            "shares.update",
            "shares.revoke");

    public static final List<String> SUBSCRIBED_EVENTS = Stream.of(DOCUMENTS, COLLECTIONS, COMMENTS, ACCESS)
            .flatMap(List::stream)
            .toList();

    public static boolean changesAccess(String event) {
        return ACCESS.contains(event);
    }

    public sealed interface Payload permits Notice, Delivery {
        JsonNode event();
    }

    public record Notice(JsonNode event) implements Payload {}

    /** The verified inbox keeps no author or comment body. Resolve the writer and parent on the selected document. */
    public record Delivery(
            JsonNode event,
            long itemId,
            long revision,
            Actor actor,
            Optional<String> subject,
            Address address,
            Optional<ItemParts.Address> messageAddress)
            implements Payload {
        public Delivery {
            if (itemId < 1 || revision < 0) throw new IllegalArgumentException("Expected a Work item");
        }
    }

    @Override
    public List<Observation> translate(Payload payloadEvent) {
        if (!(payloadEvent instanceof Delivery delivery))
            throw new IllegalArgumentException("Refresh the delivery first");
        var root = delivery.event();
        String event = root.path("event").asString("");
        var payload = root.path("payload");
        var model = payload.path("model");
        var id = reference(payload.path("id"));
        if (id.isEmpty()) return List.of();
        boolean comment = COMMENTS.contains(event);
        if (!comment && !DOCUMENTS.contains(event)) return List.of();
        var document = comment ? reference(model.path("documentId")) : id;
        if (document.isEmpty()) return List.of();
        var type = switch (event) {
            case "documents.publish" -> EventType.PUBLISHED;
            case "documents.update", "documents.title_change", "documents.restore", "documents.unarchive" ->
                EventType.NEW_VERSION;
            case "documents.archive" -> EventType.ARCHIVED;
            case "documents.delete", "documents.permanent_delete" -> EventType.REMOVED;
            case "comments.create" -> EventType.COMMENT_ADDED;
            case "comments.update" -> EventType.COMMENT_EDITED;
            case "comments.delete" -> EventType.COMMENT_REMOVED;
            default -> EventType.EDITED;
        };
        var message = comment ? id : Optional.<String>empty();
        var parent = comment ? reference(model.path("parentCommentId")) : Optional.<String>empty();
        return List.of(new Observation(
                type,
                Long.toString(delivery.itemId()),
                event,
                Optional.of(new ProviderVersion(Long.toString(delivery.revision()))),
                parent.or(() -> message),
                message.map(MessageId::new),
                parent.map(MessageId::new),
                delivery.actor(),
                delivery.subject(),
                (type.equals(EventType.PUBLISHED)
                                ? time(model.path("publishedAt"))
                                : type.equals(EventType.NEW_VERSION)
                                        ? time(model.path("updatedAt"))
                                        : Optional.<Instant>empty())
                        .or(() -> time(root.path("createdAt"))),
                delivery.address(),
                delivery.messageAddress()));
    }

    private static Optional<String> reference(JsonNode value) {
        return value.isString()
                        && !value.asString().isBlank()
                        && value.asString().length() <= 64
                ? Optional.of(value.asString())
                : Optional.empty();
    }

    private static Optional<Instant> time(JsonNode value) {
        try {
            return Optional.of(Instant.parse(value.asString("")));
        } catch (DateTimeParseException absent) {
            return Optional.empty();
        }
    }
}
