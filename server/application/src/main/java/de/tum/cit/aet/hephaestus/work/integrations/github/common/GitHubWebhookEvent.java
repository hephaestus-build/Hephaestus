package de.tum.cit.aet.hephaestus.work.integrations.github.common;

import de.tum.cit.aet.hephaestus.work.integrations.github.repository.dto.GitHubRepositoryRefDTO;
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
    /** The raw webhook action string from the JSON payload (e.g., "opened", "closed"). */
    String action();

    /** The repository where this event occurred (null for installation events). */
    @Nullable
    GitHubRepositoryRefDTO repository();
}
