package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import static de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileContent.required;
import static de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileContent.text;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.About;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Format;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Part;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.PartRef;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartList;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ReadClient;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Failure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeMap;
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

    /** A file has no comments outside its threads. */
    ItemParts.Messages messages(String item) {
        var found = new ArrayList<ItemParts.Posted>();
        for (var message : messages) {
            String parent = text(message, "parent_id");
            var root = parent.isEmpty() ? message : get(parent).orElse(null);
            var written = written(server, message);
            if (root == null || written == null || written.time() == null) continue;
            found.add(new ItemParts.Posted(
                    item,
                    required(root, "id"),
                    required(message, "id"),
                    false,
                    written.writer(),
                    written.name(),
                    written.time(),
                    required(message, "message"),
                    !text(root, "resolved_at").isEmpty()));
        }
        return new ItemParts.Messages(found, found.size() == messages.size() ? Set.of(item) : Set.of());
    }

    String revision() {
        var digest = new CanonicalDigest();
        messages.forEach(message -> digest.add(message.toString()));
        return digest.hex();
    }

    static ItemContent.@Nullable Written written(long server, JsonNode entry) {
        var user = entry.path("user");
        String id = text(user, "id");
        String handle = text(user, "handle");
        if (id.isBlank()) return null;
        return new ItemContent.Written(
                new PersonIdentity(server, id, null), handle.isBlank() ? null : handle, created(entry));
    }

    private static Instant created(JsonNode entry) {
        try {
            return Instant.parse(required(entry, "created_at"));
        } catch (DateTimeParseException _) {
            throw new Failure(FigmaApi.Reason.UNAVAILABLE);
        }
    }

    /** The point or the region of the pin inside its node. Empty for a pin on an empty spot of the canvas. */
    private static Optional<Location> pin(JsonNode meta) {
        var point = meta.path("node_offset");
        if (!point.path("x").isNumber() || !point.path("y").isNumber()) return Optional.empty();
        double x = point.path("x").asDouble();
        double y = point.path("y").asDouble();
        return Optional.of(
                meta.path("region_width").isNumber()
                                && meta.path("region_height").isNumber()
                        ? Location.region(
                                x,
                                y,
                                meta.path("region_width").asDouble(),
                                meta.path("region_height").asDouble())
                        : Location.point(x, y));
    }

    /**
     * Each comment with its thread. A reply is inside the comment that starts the thread, and is about the same node
     * and the same point in it. A comment on an empty spot of the canvas is about no part.
     */
    PartList parts(Address item) {
        var parts = new ArrayList<Part>();
        var writers = new HashMap<String, Set<PersonIdentity>>();
        for (var message : messages) {
            String id = required(message, "id");
            String parent = text(message, "parent_id");
            var root = parent.isEmpty() ? message : get(parent).orElseThrow(() -> new Failure(FigmaApi.Reason.MISSING));
            var fields = new TreeMap<String, String>();
            fields.put(PartList.THREAD, required(root, "id"));
            String resolved = text(root, "resolved_at");
            if (!resolved.isEmpty()) fields.put("resolvedAt", resolved);
            var reactions = new StringJoiner(" ");
            var reacted = new HashSet<PersonIdentity>();
            for (var reaction : message.path("reactions")) {
                reacted.add(new PersonIdentity(server, required(reaction.path("user"), "id"), null));
                reactions.add(required(reaction, "emoji"));
            }
            if (reactions.length() > 0) fields.put("reactions", reactions.toString());
            if (!reacted.isEmpty()) writers.put(id, reacted);
            var part = new Part(PartType.COMMENT, id, "-", Format.TEXT, required(message, "message")).fields(fields);
            var by = written(server, message);
            if (by != null) part = part.by(by.writer(), by.name(), by.time());
            if (!parent.isEmpty()) part = part.in(new PartRef(PartType.COMMENT, parent));
            String node = text(root.path("client_meta"), "node_id");
            if (FigmaApi.isNodeId(node))
                part = part.about(
                        new About(new PartRef(PartType.NODE, node), pin(root.path("client_meta")), Optional.empty()));
            parts.add(part);
        }
        return new PartList(parts, writers, Optional.empty()).digested(item);
    }
}
