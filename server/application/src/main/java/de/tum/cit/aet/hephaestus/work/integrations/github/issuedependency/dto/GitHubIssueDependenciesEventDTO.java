package de.tum.cit.aet.hephaestus.work.integrations.github.issuedependency.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubWebhookEvent;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.dto.GitHubRepositoryRefDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.dto.GitHubUserDTO;
import org.jspecify.annotations.Nullable;

/**
 * DTO for GitHub issue_dependencies webhook events. {@code repository} is the reporting side's repository;
 * the other side's is {@code blocking_issue_repo} or {@code blocked_issue_repo}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GitHubIssueDependenciesEventDTO(
        @JsonProperty("action") String action,
        @JsonProperty("blocked_issue") GitHubIssueDTO blockedIssue,
        @JsonProperty("blocked_issue_repo") @Nullable GitHubRepositoryRefDTO blockedIssueRepo,
        @JsonProperty("blocking_issue") GitHubIssueDTO blockingIssue,
        @JsonProperty("blocking_issue_repo") @Nullable GitHubRepositoryRefDTO blockingIssueRepo,
        @JsonProperty("repository") GitHubRepositoryRefDTO repository,
        @JsonProperty("sender") GitHubUserDTO sender)
        implements GitHubWebhookEvent {
    public GitHubEventAction.IssueDependency actionType() {
        return GitHubEventAction.IssueDependency.fromString(action);
    }

    @Override
    public GitHubRepositoryRefDTO repository() {
        return repository;
    }
}
