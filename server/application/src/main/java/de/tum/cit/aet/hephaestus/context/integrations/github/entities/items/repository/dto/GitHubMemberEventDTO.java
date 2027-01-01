package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubWebhookEvent;

/**
 * DTO for GitHub member webhook events (collaborator changes).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GitHubMemberEventDTO(
        @JsonProperty("action") String action,
        @JsonProperty("member") GitHubUserDTO member,
        @JsonProperty("repository") GitHubRepositoryRefDTO repository,
        @JsonProperty("sender") GitHubUserDTO sender)
        implements GitHubWebhookEvent {
    public GitHubEventAction.Member actionType() {
        return GitHubEventAction.Member.fromString(action);
    }

    @Override
    public GitHubRepositoryRefDTO repository() {
        return repository;
    }
}
