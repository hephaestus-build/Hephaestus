package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubWebhookEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.dto.GitHubRepositoryRefDTO;
import org.jspecify.annotations.Nullable;

/**
 * DTO for GitHub label webhook events.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GitHubLabelEventDTO(
        @JsonProperty("action") String action,
        @JsonProperty("label") @Nullable GitHubLabelDTO label,
        @JsonProperty("repository") @Nullable GitHubRepositoryRefDTO repository,
        @JsonProperty("sender") @Nullable GitHubUserDTO sender)
        implements GitHubWebhookEvent {
    public GitHubEventAction.Label actionType() {
        return GitHubEventAction.Label.fromString(action);
    }

    @Override
    public @Nullable GitHubRepositoryRefDTO repository() {
        return repository;
    }
}
