package de.tum.cit.aet.hephaestus.work.integrations.figma;

import static de.tum.cit.aet.hephaestus.work.integrations.figma.FigmaFileContent.required;
import static de.tum.cit.aet.hephaestus.work.integrations.figma.FigmaFileContent.text;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ReadClient;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaApi;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaApi.Failure;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/** Figma replies point to a root comment and inherit its pin. A file version does not identify a conversation. */
record FigmaFileComments(long server, List<JsonNode> messages) {
    static FigmaFileComments read(ReadClient client, String key) {
        var comments = client.send(FigmaApi.COMMENTS, key).path("comments");
        if (!comments.isArray()) throw new Failure(FigmaApi.Reason.UNAVAILABLE);
        var ids = new HashSet<String>();
        var messages = new ArrayList<JsonNode>();
        for (var message : comments) {
            if (!key.equals(required(message, "file_key")) || !ids.add(required(message, "id")))
                throw new Failure(FigmaApi.Reason.UNAVAILABLE);
            messages.add(message);
        }
        messages.sort(Comparator.comparing((JsonNode message) -> Instant.parse(required(message, "created_at")))
                .thenComparing(message -> required(message, "id")));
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

    String revision() {
        var digest = new CanonicalDigest();
        messages.forEach(message -> digest.add(message.toString()));
        return digest.hex();
    }

    ItemParts.Content content(String item) {
        var parts = new ArrayList<ItemContent.Part>();
        var writers = new HashSet<PersonIdentity>();
        for (var message : messages) {
            String id = required(message, "id");
            String parent = text(message, "parent_id");
            var root = parent.isEmpty() ? message : get(parent).orElseThrow(() -> new Failure(FigmaApi.Reason.MISSING));
            var user = message.path("user");
            writers.add(new PersonIdentity(server, required(user, "id"), null));
            String pin = root.path("client_meta").isObject()
                    ? root.path("client_meta").toString()
                    : "";
            var body = new StringBuilder(text(user, "handle")).append(" · ").append(required(message, "created_at"));
            if (!parent.isEmpty()) body.append(" · reply to ").append(parent);
            if (!pin.isEmpty()) body.append(" · ").append(pin);
            if (!text(root, "resolved_at").isEmpty()) body.append(" · resolved");
            body.append("\n").append(required(message, "message"));
            for (var reaction : message.path("reactions")) {
                writers.add(new PersonIdentity(server, required(reaction.path("user"), "id"), null));
                body.append("\n")
                        .append(text(reaction.path("user"), "handle"))
                        .append(" ")
                        .append(required(reaction, "emoji"));
            }
            parts.add(new ItemContent.Part(id, ItemContent.Kind.TEXT, body.toString(), List.of()));
        }
        return new ItemParts.Content(new ItemContent(item, revision(), parts), writers, Optional.empty());
    }
}
