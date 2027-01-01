package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import static de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileContent.required;
import static de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileContent.text;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ReadClient;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Failure;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

/** Figma replies point to a root comment and inherit its pin. A file version does not identify a conversation. */
record FigmaFileComments(long server, List<JsonNode> messages) {
    static final String ACKNOWLEDGEMENT = ":eyes:";

    static FigmaFileComments read(ReadClient client, String key) {
        var comments = includingAcknowledgements(client, key);
        // Adding and withdrawing our temporary reaction cannot change the question we are answering.
        for (var message : comments.messages()) {
            if (message.path("reactions") instanceof ArrayNode reactions) {
                for (int i = reactions.size() - 1; i >= 0; i--) {
                    var reaction = reactions.path(i);
                    if (ACKNOWLEDGEMENT.equals(text(reaction, "emoji"))
                            && client.principal().account().equals(text(reaction.path("user"), "id")))
                        reactions.remove(i);
                }
            }
        }
        return comments;
    }

    static FigmaFileComments includingAcknowledgements(ReadClient client, String key) {
        var comments = client.send(FigmaApi.COMMENTS, key).path("comments");
        if (!comments.isArray()) throw new Failure(FigmaApi.Reason.UNAVAILABLE);
        var ids = new HashSet<String>();
        var messages = new ArrayList<JsonNode>();
        for (var message : comments) {
            if (!key.equals(required(message, "file_key")) || !ids.add(required(message, "id")))
                throw new Failure(FigmaApi.Reason.UNAVAILABLE);
            messages.add(message);
        }
        messages.sort(
                Comparator.comparing(FigmaFileComments::created).thenComparing(message -> required(message, "id")));
        return new FigmaFileComments(client.principal().server(), List.copyOf(messages));
    }

    Optional<JsonNode> get(String id) {
        return messages.stream()
                .filter(message -> id.equals(required(message, "id")))
                .findFirst();
    }

    FigmaFileComments thread(String root) {
        var comment = get(root).orElseThrow(() -> new Failure(FigmaApi.Reason.MISSING));
        if (!text(comment, "parent_id").isEmpty()) throw new Failure(FigmaApi.Reason.REFUSED);
        return new FigmaFileComments(
                server,
                messages.stream()
                        .filter(message ->
                                root.equals(required(message, "id")) || root.equals(text(message, "parent_id")))
                        .toList());
    }

    ItemParts.Content discussion(String item, String member) {
        var message = get(member).orElseThrow(() -> new Failure(FigmaApi.Reason.MISSING));
        if (text(message, "parent_id").isEmpty()) return thread(member).content(item);
        var root = get(required(message, "parent_id")).orElseThrow(() -> new Failure(FigmaApi.Reason.MISSING));
        return new FigmaFileComments(server, List.of(root, message)).content(item, List.of(message));
    }

    /** A file has no comments outside its threads. */
    ItemParts.Messages messages(String item) {
        var found = new ArrayList<ItemParts.Posted>();
        for (var message : messages) {
            String parent = text(message, "parent_id");
            var root = parent.isEmpty() ? message : get(parent).orElse(null);
            var byline = byline(server, message, revision());
            if (root == null || byline == null) continue;
            found.add(new ItemParts.Posted(
                    item,
                    required(root, "id"),
                    required(message, "id"),
                    false,
                    byline.writer(),
                    byline.name(),
                    byline.time(),
                    required(message, "message"),
                    !text(root, "resolved_at").isEmpty()));
        }
        return new ItemParts.Messages(found, Set.of(item));
    }

    String revision() {
        var digest = new CanonicalDigest();
        messages.forEach(message -> digest.add(message.toString()));
        return digest.hex();
    }

    static ItemContent.@Nullable Byline byline(long server, JsonNode entry, String revision) {
        var user = entry.path("user");
        String id = text(user, "id");
        String handle = text(user, "handle");
        if (id.isBlank()) return null;
        return new ItemContent.Byline(
                new PersonIdentity(server, id, null), handle.isBlank() ? null : handle, created(entry), revision);
    }

    private static Instant created(JsonNode entry) {
        try {
            return Instant.parse(required(entry, "created_at"));
        } catch (DateTimeParseException _) {
            throw new Failure(FigmaApi.Reason.UNAVAILABLE);
        }
    }

    private static String pin(JsonNode meta) {
        String frame = text(meta, "node_id");
        var point = frame.isEmpty() ? meta : meta.path("node_offset");
        var label = new StringBuilder(frame.isEmpty() ? "" : "Frame " + frame);
        if (point.path("x").isNumber() && point.path("y").isNumber()) {
            if (frame.isEmpty()) label.append("Canvas");
            label.append(" at (")
                    .append(point.path("x"))
                    .append(", ")
                    .append(point.path("y"))
                    .append(")");
        }
        if (meta.path("region_width").isNumber() && meta.path("region_height").isNumber()) {
            label.append(" · ").append(meta.path("region_width")).append(" × ").append(meta.path("region_height"));
            String corner = text(meta, "comment_pin_corner");
            label.append(" · pin at ").append(corner.isEmpty() ? "bottom-right" : corner);
        }
        return label.toString();
    }

    ItemParts.Content content(String item) {
        return content(item, messages);
    }

    private ItemParts.Content content(String item, List<JsonNode> selected) {
        var parts = new ArrayList<ItemContent.Part>();
        var writers = new HashSet<PersonIdentity>();
        for (var message : selected) {
            String id = required(message, "id");
            String parent = text(message, "parent_id");
            var root = parent.isEmpty() ? message : get(parent).orElseThrow(() -> new Failure(FigmaApi.Reason.MISSING));
            String pin = pin(root.path("client_meta"));
            var location = new StringJoiner(" · ");
            if (!parent.isEmpty()) location.add("Reply to " + parent);
            if (!pin.isEmpty()) location.add(pin);
            if (!text(root, "resolved_at").isEmpty()) location.add("Resolved");
            var body = new StringBuilder();
            if (location.length() > 0) body.append(location).append("\n");
            body.append(required(message, "message"));
            for (var reaction : message.path("reactions")) {
                writers.add(new PersonIdentity(server, required(reaction.path("user"), "id"), null));
                body.append("\n").append(required(reaction, "emoji"));
            }
            parts.add(new ItemContent.Part(
                    id,
                    ItemContent.Kind.TEXT,
                    body.toString(),
                    List.of(),
                    byline(server, message, CanonicalDigest.sha256Hex(message.toString()))));
        }
        return new ItemParts.Content(new ItemContent(item, revision(), parts), writers, Optional.empty());
    }
}
