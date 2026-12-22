package de.tum.cit.aet.hephaestus.practices.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * The sources that a result's stored evidence and example name. A new result records its kinds through this extraction.
 * The upgrade of earlier results ({@link ResultSourceKindsChange}) has its own copy, which stays as it is when this one
 * changes.
 */
public final class EvidenceSources {
    private EvidenceSources() {}

    /** The citations of the evidence, its open questions and the example. */
    public static List<JsonNode> citations(@Nullable JsonNode evidence, @Nullable JsonNode example) {
        List<JsonNode> all = new ArrayList<>();
        if (evidence != null) {
            evidence.path("citations").forEach(all::add);
            for (JsonNode question : evidence.path("openQuestions")) {
                if (question.path("citation").isObject()) all.add(question.path("citation"));
            }
        }
        if (example != null && example.path("citation").isObject()) all.add(example.path("citation"));
        return List.copyOf(all);
    }

    /**
     * The distinct source kinds that a result rests on: those its citations name, and those its search or
     * inapplicability warrant consulted. Admission holds a result to the same sources. A Does not apply that a
     * practice's path check proved cites nothing but rests on the source that the check read. Null when a citation or
     * a warrant names a source that is not a string, which withholds the result.
     */
    public static @Nullable List<String> sourceKinds(@Nullable JsonNode evidence, @Nullable JsonNode example) {
        Set<String> kinds = new TreeSet<>();
        for (JsonNode citation : citations(evidence, example)) {
            if (!citation.path("sourceKind").isString()) return null;
            kinds.add(citation.path("sourceKind").asString());
        }
        if (evidence != null) {
            for (String warrant : List.of("search", "inapplicability")) {
                for (JsonNode consulted : evidence.path(warrant).path("consulted")) {
                    if (!consulted.isString()) return null;
                    kinds.add(consulted.asString());
                }
            }
        }
        return List.copyOf(kinds);
    }
}
