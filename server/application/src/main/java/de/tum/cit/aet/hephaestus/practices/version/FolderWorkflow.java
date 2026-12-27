package de.tum.cit.aet.hephaestus.practices.version;

import java.util.Map;

/**
 * The workflow package in a practice folder.
 *
 * @param key the key of the package in its workspace
 * @param practice the key under which the package holds this practice
 * @param files each text by its path in the package, such as {@code workflow.json}
 */
public record FolderWorkflow(String key, String practice, Map<String, String> files) {
    public FolderWorkflow {
        files = Map.copyOf(files);
    }
}
