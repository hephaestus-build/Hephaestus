package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common;

import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.dto.GitHubRepositoryRefDTO;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Common interface for all GitHub webhook event DTOs.
 *
 * <p>Each webhook event provides:
 * <ul>
 *   <li>{@link #action()} - the raw action string from the JSON payload</li>
 *   <li>{@link #repository()} - the repository where the event occurred (null for installation events)</li>
 * </ul>
 */
public interface GitHubWebhookEvent {
    /** GitHub includes the previous value, including null, for each edited field. */
    static Set<String> editedFields(@Nullable Map<String, Object> changes) {
        if (changes == null) return Set.of();
        var fields = new HashSet<String>();
        for (String field : List.of("title", "body")) {
            if (changes.get(field) instanceof Map<?, ?> change && change.containsKey("from")) fields.add(field);
        }
        return fields;
    }

    /** The raw webhook action string from the JSON payload (e.g., "opened", "closed"). */
    String action();

    /** The repository where this event occurred (null for installation events). */
    @Nullable
    GitHubRepositoryRefDTO repository();
}
