package de.tum.cit.aet.hephaestus.reviews.runs;

import java.util.Map;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** The names under which a run reads each type of part. A type without a name of its own here is read under its type. */
final class PartNames {
    static final Map<String, String> ALL = Map.of(
            "text", "description",
            "comment", "discussion",
            "review", "reviews",
            "commit", "commits",
            "changed_file", "change",
            "file", "repository");
    private static final Map<String, String> TYPES =
            ALL.entrySet().stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getValue, Map.Entry::getKey));

    private PartNames() {}

    static String read(String type) {
        return ALL.getOrDefault(type, type);
    }

    static String type(String read) {
        return TYPES.getOrDefault(read, read);
    }

    /** The result with the name of each subject that the proof of its reads knows. */
    static JsonNode read(JsonNode result) {
        var named = result.deepCopy();
        for (var list : new String[] {"checks", "findings"}) for (var one : named.path(list)) name(one.path("subject"));
        for (var scope : named.path("scopes")) for (var left : scope.path("notChecked")) name(left.path("subject"));
        return named;
    }

    private static void name(JsonNode subject) {
        if (subject instanceof ObjectNode one && one.has("partType"))
            one.put("part", read(one.path("partType").asString()));
    }
}
