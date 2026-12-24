package de.tum.cit.aet.hephaestus.connections.provider.outline;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * A deletion that a delivery reports so completely that nobody asks Outline about it.
 *
 * @param type whether {@code id} names a document or a collection
 * @param at when it happened: the last change of a document, or the time of the delivery for a collection. {@code null}
 *     only for a collection whose delivery has no time.
 */
public record OutlineDeletion(
        OutlineEventType type, String id, @Nullable Instant at) {
    private static final Set<String> DOCUMENT_EVENTS = Set.of("documents.delete", "documents.permanent_delete");
    private static final String COLLECTION_EVENT = "collections.delete";

    /** Whether the event says that a document or a collection is deleted, with or without the time. */
    public static boolean isReportedBy(String event) {
        return isOfDocument(event) || COLLECTION_EVENT.equals(event);
    }

    /** Whether the event says that a document is deleted, with or without the time. */
    public static boolean isOfDocument(String event) {
        return DOCUMENT_EVENTS.contains(event);
    }

    /**
     * The deletion in a verified delivery. Empty for another event, and for a document that the delivery does not show as
     * deleted at a time. Outline describes a document as it is when it sends the delivery, so one that was restored since
     * then is not deleted here, and one that was removed for good is absent. The handler reads the document in Outline then.
     */
    public static Optional<OutlineDeletion> in(JsonNode delivery) {
        String event = delivery.path("event").asString("");
        JsonNode payload = delivery.path("payload");
        String id = payload.path("id").asString("");
        if (id.isBlank()) return Optional.empty();
        if (COLLECTION_EVENT.equals(event))
            return Optional.of(new OutlineDeletion(OutlineEventType.COLLECTION, id, time(delivery.path("createdAt"))));
        if (!isOfDocument(event)) return Optional.empty();
        JsonNode document = payload.path("model");
        if (time(document.path("deletedAt")) == null) return Optional.empty();
        return Optional.ofNullable(time(document.path("updatedAt")))
                .map(at -> new OutlineDeletion(OutlineEventType.DOCUMENT, id, at));
    }

    private static @Nullable Instant time(JsonNode value) {
        try {
            return Instant.parse(value.asString(""));
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
