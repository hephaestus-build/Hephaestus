package de.tum.cit.aet.hephaestus.connections.provider.outline.webhook;

import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineEventType;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * A deletion that a delivery reports so completely that nobody asks Outline about it.
 *
 * @param type whether {@code id} names a document or a collection
 * @param at when it happened: the last change of a document, or the time of the delivery for a collection. {@code null}
 *     only for a collection whose delivery has no time.
 */
record OutlineDeletion(
        OutlineEventType type, String id, @Nullable Instant at) {
    /**
     * The deletion in a verified delivery. Empty for another event, and for a document that the delivery does not show as
     * deleted at a time. Outline describes a document as it is when it sends the delivery, so one that was restored since
     * then is not deleted here, and one that was removed for good is absent. The handler reads the document in Outline then.
     */
    static Optional<OutlineDeletion> in(JsonNode delivery) {
        String event = delivery.path("event").asString("");
        JsonNode payload = delivery.path("payload");
        String id = payload.path("id").asString("");
        if (id.isBlank()) return Optional.empty();
        if (!OutlineEventType.reportsDeletion(event)) return Optional.empty();
        if (!OutlineEventType.deletesDocument(event))
            return Optional.of(new OutlineDeletion(OutlineEventType.COLLECTION, id, time(delivery.path("createdAt"))));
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
