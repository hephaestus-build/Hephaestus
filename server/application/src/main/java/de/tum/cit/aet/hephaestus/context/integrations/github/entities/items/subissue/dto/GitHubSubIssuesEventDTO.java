package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.subissue.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubWebhookEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.dto.GitHubRepositoryRefDTO;
import org.jspecify.annotations.Nullable;

/**
 * DTO for GitHub sub_issues webhook events. {@code repository} is the reporting side's repository; the
 * other side's is {@code sub_issue_repo} or {@code parent_issue_repo}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GitHubSubIssuesEventDTO(
        @JsonProperty("action") String action,
        @JsonProperty("sub_issue") GitHubIssueDTO subIssue,
        @JsonProperty("sub_issue_repo") @Nullable GitHubRepositoryRefDTO subIssueRepo,
        @JsonProperty("parent_issue") GitHubIssueDTO parentIssue,
        @JsonProperty("parent_issue_repo") @Nullable GitHubRepositoryRefDTO parentIssueRepo,
        @JsonProperty("repository") GitHubRepositoryRefDTO repository,
        @JsonProperty("sender") GitHubUserDTO sender)
        implements GitHubWebhookEvent {
    public GitHubEventAction.SubIssue actionType() {
        return GitHubEventAction.SubIssue.fromString(action);
    }

    @Override
    public GitHubRepositoryRefDTO repository() {
        return repository;
    }
}
