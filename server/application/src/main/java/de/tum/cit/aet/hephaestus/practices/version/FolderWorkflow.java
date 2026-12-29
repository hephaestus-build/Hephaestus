package de.tum.cit.aet.hephaestus.practices.version;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * The workflow package in a practice folder.
 *
 * @param key the key of the package in its workspace
 * @param practice the key under which the package holds this practice
 * @param files each text by its path in the package, such as {@code workflow.json}
 */
public record FolderWorkflow(
        String key, @JsonProperty("practiceKey") String practice, Map<String, String> files) {
    public String digest() {
        return WorkflowFiles.digest(new TreeMap<>(files));
    }

    public FolderWorkflow {
        Objects.requireNonNull(key);
        Objects.requireNonNull(practice);
        // A catalog ETag must survive a round trip through jsonb, which orders keys differently.
        files = Collections.unmodifiableSortedMap(new TreeMap<>(Map.copyOf(files)));
    }
}
