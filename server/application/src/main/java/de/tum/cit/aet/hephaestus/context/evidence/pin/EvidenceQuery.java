package de.tum.cit.aet.hephaestus.context.evidence.pin;

import tools.jackson.databind.JsonNode;

final class EvidenceQuery {
    private EvidenceQuery() {}

    static void path(String value) {
        if (value.length() > 1024 || value.contains("\\") || value.chars().anyMatch(Character::isISOControl))
            throw invalid();
        for (var part : value.split("/", -1)) {
            if (part.isBlank() || part.equals("..") || part.equals(".")) throw invalid();
        }
    }

    static String text(JsonNode node, String name) {
        var field = node.path(name);
        if (!field.isString() || field.asString().isBlank() || field.asString().length() > 1024) throw invalid();
        return field.asString();
    }

    static int line(JsonNode node, String name) {
        var field = node.path(name);
        if (!field.isIntegralNumber() || !field.canConvertToInt() || field.asInt() < 1) throw invalid();
        return field.asInt();
    }

    static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid evidence request");
    }
}
