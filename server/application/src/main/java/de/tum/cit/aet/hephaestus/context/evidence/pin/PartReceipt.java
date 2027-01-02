package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.security.HiddenCharacters;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Only an opened passage gives the caller bytes to cite. Discovery and searches give no passages. */
final class PartReceipt {
    private static final List<String> FACTS = List.of("fields", "writer", "parent", "about", "aboutNow");

    private PartReceipt() {}

    static boolean accepts(JsonNode query) {
        return Set.of("find", "open", "follow", "search", "history")
                        .contains(query.path("op").asString(""))
                && !query.has("scope");
    }

    static JsonNode query(String operation, JsonNode input) {
        if (!(input instanceof ObjectNode fields) || fields.has("op")) throw EvidenceQuery.invalid();
        var query = fields.deepCopy().put("op", operation);
        if (!accepts(query)) throw EvidenceQuery.invalid();
        return query;
    }

    static CanonicalDigest question(PinnedRead work, JsonNode query) {
        var hash = new CanonicalDigest().add(work.binding());
        for (var key : new TreeSet<>(query.propertyNames()))
            hash.add(key).add(query.required(key).toString());
        return hash;
    }

    static ObjectNode answer(PinnedRead work, JsonNode query, JsonNode result) {
        var answer = EvidenceService.JSON.createObjectNode();
        answer.set("result", result);
        var receipt = answer.putObject("receipt");
        var pages = answer.putArray("pages");
        var hash = question(work, query);
        var opened = result.path("state").asString().equals("opened");
        var candidates = result.path("state").asString().equals("candidates");
        var id = hash.add(result.toString()).hex();
        var events = result.path("state").asString().equals("events");
        var scope = query.path("op").asString().equals("follow") ? query.path("relation") : query.path("partType");
        receipt.put("id", id)
                .put("scope", scope.asString(query.path("op").asString().equals("history") ? "history" : "items"));
        receipt.set("query", query);
        receipt.set("pin", work.pin());
        if (opened) {
            for (var section : result.required("content")) {
                var format = section.path("format").asString();
                // The receipt binds the caption to the exact image digest and bytes. A placeholder proves nothing.
                if (!Set.of("text", "code", "table").contains(format)
                        && !(format.equals("image") && result.hasNonNull("image"))) continue;
                String text = section.required("content").asString();
                if (text.isEmpty()) continue;
                String page = id + "." + pages.size();
                // The path is what a person reads: the key of the part.
                var place = pages.addObject()
                        .put("id", page)
                        .put("receipt", id)
                        .put("path", section.required("partKey").asString());
                for (var name : List.of("partType", "partKey", "version")) place.set(name, section.required(name));
                place.put("revision", result.required("version").asString())
                        .put("source", "part:" + page)
                        .put("text", text)
                        .put("plain", HiddenCharacters.mark(text))
                        .put("from", 1)
                        .put("to", 1 + (int) text.chars().filter(c -> c == '\n').count());
                // What the tool says about the part comes with its first passage.
                for (var fact : FACTS) if (section.has(fact)) place.set(fact, section.required(fact));
            }
        }
        int count =
                opened ? pages.size() : result.path(events ? "events" : "items").size();
        var omitted = receipt.putArray("omitted");
        receipt.put("scanned", count).put("matches", count);
        boolean complete = !result.has("cursor")
                && !result.has("gap")
                && (opened || (candidates && result.hasNonNull("completeAt")));
        if (complete) receipt.put("status", "complete").put("total", count);
        else {
            var status = opened || candidates || events
                    ? "partial"
                    : switch (result.path("reason").asString("")) {
                        case "refused" -> "withheld";
                        case "unsupported" -> "unsupported";
                        default -> "unavailable";
                    };
            receipt.put("status", status).putNull("total");
            omitted.addObject()
                    .put("reason", status.equals("partial") ? "INCOMPLETE" : status.toUpperCase(Locale.ROOT));
            if (result.has("cursor")) receipt.set("cursor", result.required("cursor"));
        }
        return answer;
    }
}
