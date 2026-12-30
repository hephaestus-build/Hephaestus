package de.tum.cit.aet.hephaestus.work.integrations.github.label.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubWebhookEvent;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.dto.GitHubRepositoryRefDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.dto.GitHubUserDTO;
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
