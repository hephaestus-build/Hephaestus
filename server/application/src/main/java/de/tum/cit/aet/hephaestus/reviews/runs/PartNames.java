package de.tum.cit.aet.hephaestus.reviews.runs;

import java.util.Map;

/**
 * The types of part that a run of criteria reads. A run reads each type under the name of the type, so the name that a
 * run gets for a type is the type.
 */
final class PartNames {
    static final Map<String, String> ALL = Map.of(
            "text", "text",
            "comment", "comment",
            "review", "review",
            "commit", "commit",
            "changed_file", "changed_file",
            "file", "file");

    private PartNames() {}
}
