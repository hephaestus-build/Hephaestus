package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubWebhookEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.dto.GitHubLabelDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.dto.GitHubRepositoryRefDTO;
import java.util.Map;

/**
 * DTO for GitHub issue webhook event payloads.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GitHubIssueEventDTO(
        @JsonProperty("action") String action,
        @JsonProperty("issue") GitHubIssueDTO issue,
        @JsonProperty("repository") GitHubRepositoryRefDTO repository,
        @JsonProperty("organization") GitHubOrgRefDTO organization,
        @JsonProperty("sender") GitHubUserDTO sender,
        @JsonProperty("label") GitHubLabelDTO label,
        @JsonProperty("type") GitHubIssueTypeDTO issueType,
        @JsonProperty("changes") Map<String, Object> changes)
        implements GitHubWebhookEvent {
    public GitHubEventAction.Issue actionType() {
        return GitHubEventAction.Issue.fromString(action);
    }

    /**
     * DTO for organization reference in issue events.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GitHubOrgRefDTO(
            @JsonProperty("id") Long id,
            @JsonProperty("login") String login) {}
}
