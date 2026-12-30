package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewthread.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubWebhookEvent;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.dto.GitHubRepositoryRefDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.dto.GitHubUserDTO;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * DTO for GitHub pull_request_review_thread webhook events.
 *
 * @param updatedAt when the event happened: the resolution's own time, which the GraphQL thread never carries
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GitHubPullRequestReviewThreadEventDTO(
        @JsonProperty("action") String action,
        @JsonProperty("thread") GitHubThreadDTO thread,
        @JsonProperty("pull_request") GitHubPullRequestDTO pullRequest,
        @JsonProperty("updated_at") @Nullable Instant updatedAt,
        @JsonProperty("repository") GitHubRepositoryRefDTO repository,
        @JsonProperty("sender") GitHubUserDTO sender)
        implements GitHubWebhookEvent {
    public GitHubEventAction.PullRequestReviewThread actionType() {
        return GitHubEventAction.PullRequestReviewThread.fromString(action);
    }

    @Override
    public GitHubRepositoryRefDTO repository() {
        return repository;
    }

    /** GitHub supplies the node id and current comments. The first comment can change after a deletion. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GitHubThreadDTO(
            @JsonProperty("node_id") String nodeId,
            @JsonProperty("comments") List<GitHubThreadCommentDTO> comments,
            @JsonProperty("diff_side") String diffSide,
            @JsonProperty("line") Integer line,
            @JsonProperty("start_line") Integer startLine,
            @JsonProperty("path") String path) {
        public @Nullable Long getFirstCommentId() {
            if (comments == null || comments.isEmpty()) {
                return null;
            }
            return comments.get(0).id();
        }
    }

    /**
     * DTO for a comment within the thread. We only need the ID field for thread identification.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GitHubThreadCommentDTO(@JsonProperty("id") Long id) {}
}
