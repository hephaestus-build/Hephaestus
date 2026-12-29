package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

public final class ReviewStepContent {
    private ReviewStepContent() {}

    static JsonNode masked(JsonNode value) {
        var nodes = JsonNodeFactory.instance;
        if (value.isString()) return nodes.stringNode(masked(value.asString()));
        if (value.isArray()) {
            var result = nodes.arrayNode();
            value.forEach(item -> result.add(masked(item)));
            return result;
        }
        if (value.isObject()) {
            var result = nodes.objectNode();
            value.properties().forEach(field -> result.set(masked(field.getKey()), masked(field.getValue())));
            return result;
        }
        return value;
    }

    static String masked(String text) {
        var valid = new StringBuilder();
        CredentialForm.withoutValues(text)
                .codePoints()
                .forEach(cp -> valid.appendCodePoint(
                        cp == 0 || (cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE) ? 0xFFFD : cp));
        return valid.toString();
    }

    public static boolean isEvidence(JsonNode value) {
        return value.isObject()
                && value.path("path").isString()
                && value.path("quote").isString();
    }

    public static Set<UUID> earlierFeedback(JsonNode readerPlan) {
        return readerPlan
                .path("history")
                .valueStream()
                .map(id -> UUID.fromString(id.asString()))
                .collect(Collectors.toUnmodifiableSet());
    }

    private static boolean isPlace(JsonNode value) {
        return value.path("source").isString()
                && value.path("line").isIntegralNumber()
                && value.path("endLine").isIntegralNumber();
    }

    static void linkPlaces(JsonNode value, UUID id, ReviewStepKind kind, ArrayNode places) {
        if (value instanceof ObjectNode place && isEvidence(place)) {
            if (kind == ReviewStepKind.AGENT || !place.path("call").isString()) place.put("call", id.toString());
            if (!isPlace(place)) return;
            for (var kept : places) if (kept.equals(place)) return;
            places.add(place);
        } else if (value.isObject() || value.isArray()) {
            value.forEach(each -> linkPlaces(each, id, kind, places));
        }
    }

    static int bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }
}
