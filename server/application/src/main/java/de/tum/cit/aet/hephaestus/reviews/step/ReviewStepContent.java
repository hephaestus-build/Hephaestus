package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import java.nio.charset.StandardCharsets;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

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

    public static boolean isPlace(JsonNode value) {
        return value.isObject()
                && value.path("source").isString()
                && value.path("path").isString()
                && value.path("line").isIntegralNumber()
                && value.path("endLine").isIntegralNumber()
                && value.path("added").isBoolean()
                && value.path("quote").isString();
    }

    static int bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }
}
