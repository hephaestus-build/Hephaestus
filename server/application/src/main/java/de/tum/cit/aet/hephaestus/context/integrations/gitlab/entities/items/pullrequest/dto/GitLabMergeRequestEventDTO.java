package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabEventAction;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookLabel;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookUser;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * DTO for GitLab merge request webhook events.
 * <p>
 * Maps {@code object_kind: "merge_request"} payloads from GitLab webhooks.
 * Supports actions: open, close, reopen, merge, update, approved, unapproved.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GitLabMergeRequestEventDTO(
        @JsonProperty("object_kind") @NonNull String objectKind,
        @JsonProperty("event_type") @NonNull String eventType,
        @Nullable GitLabWebhookUser user,
        @Nullable GitLabWebhookProject project,
        @JsonProperty("object_attributes") @Nullable ObjectAttributes objectAttributes,
        @Nullable List<GitLabWebhookLabel> labels,
        @Nullable List<GitLabWebhookUser> assignees,
        @Nullable List<GitLabMergeRequestReviewerDTO> reviewers,
        @Nullable Changes changes) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Changes(
            @Nullable ReviewersChange reviewers,
            @Nullable Change<String> title,
            @Nullable Change<String> description,
            @Nullable Change<Boolean> draft,
            @JsonProperty("work_in_progress") @Nullable Change<Boolean> workInProgress) {
        public Set<String> authoredFields() {
            var fields = new HashSet<String>();
            if (title != null && title.changed()) fields.add("title");
            if (description != null && description.changed()) fields.add("body");
            return fields;
        }

        public boolean changedDraft(boolean current) {
            var transition = draft != null ? draft : workInProgress;
            return transition != null
                    && Boolean.valueOf(!current).equals(transition.previous())
                    && Boolean.valueOf(current).equals(transition.current());
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Change<T>(@Nullable T previous, @Nullable T current) {
        boolean changed() {
            return !Objects.equals(previous, current);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ReviewersChange(
            @Nullable List<GitLabMergeRequestReviewerDTO> previous,
            @Nullable List<GitLabMergeRequestReviewerDTO> current) {}

    /**
     * The people whom this webhook's user asked for a review: every reviewer of a new merge request, then each one that
     * an update added. GitLab marks a repeated request of a standing reviewer itself, from 18.6 on.
     *
     * @see <a href="https://gitlab.com/gitlab-org/gitlab/-/blob/v18.6.0-ee/app/models/concerns/issuable.rb#L589-L611">GitLab's reviewer changes</a>
     */
    public List<GitLabWebhookUser> askedReviewers() {
        if (objectAttributes == null || objectAttributes.isSystemInitiated()) return List.of();
        if (actionType() == GitLabEventAction.OPEN) {
            return currentReviewers().stream()
                    .map(GitLabMergeRequestReviewerDTO::user)
                    .toList();
        }
        var change = changes == null ? null : changes.reviewers();
        if (change == null || change.current() == null) return List.of();
        Set<Long> before = new HashSet<>();
        if (change.previous() != null) change.previous().forEach(reviewer -> before.add(reviewer.id()));
        return change.current().stream()
                .filter(reviewer -> !before.contains(reviewer.id()) || Boolean.TRUE.equals(reviewer.reRequested()))
                .map(GitLabMergeRequestReviewerDTO::user)
                .toList();
    }

    /** The people whom this webhook's user asks no longer. */
    public List<GitLabWebhookUser> removedReviewers() {
        var change = changes == null ? null : changes.reviewers();
        if (change == null
                || change.previous() == null
                || objectAttributes == null
                || objectAttributes.isSystemInitiated()) return List.of();
        Set<Long> now = new HashSet<>();
        if (change.current() != null) change.current().forEach(reviewer -> now.add(reviewer.id()));
        return change.previous().stream()
                .filter(reviewer -> !now.contains(reviewer.id()))
                .map(GitLabMergeRequestReviewerDTO::user)
                .toList();
    }

    /**
     * The assignees now. GitLab leaves the key out of every merge request webhook when there are none, so an absent
     * list is an empty one.
     *
     * @see <a href="https://gitlab.com/gitlab-org/gitlab/-/blob/v18.4.0-ee/lib/gitlab/data_builder/issuable.rb#L28">GitLab's issuable webhook data builder</a>
     */
    public List<GitLabWebhookUser> currentAssignees() {
        return assignees == null ? List.of() : assignees;
    }

    /**
     * The reviewers now, each with their review state. GitLab leaves the key out of every merge request webhook when
     * there are none, so an absent list is an empty one: the last reviewer was removed.
     *
     * @see <a href="https://gitlab.com/gitlab-org/gitlab/-/blob/v18.4.0-ee/lib/gitlab/data_builder/issuable.rb#L30-31">GitLab's issuable webhook data builder</a>
     */
    public List<GitLabMergeRequestReviewerDTO> currentReviewers() {
        return reviewers == null ? List.of() : reviewers;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ObjectAttributes(
            @Nullable Long id,
            @Nullable Integer iid,
            @NonNull String title,
            String description,
            @Nullable String state,
            @NonNull String action,
            @JsonProperty("source_branch") @NonNull String sourceBranch,
            @JsonProperty("target_branch") @NonNull String targetBranch,
            @Nullable Boolean draft,
            @JsonProperty("author_id") @NonNull Long authorId,
            @JsonProperty("merge_user_id") @Nullable Long mergeUserId,
            @JsonProperty("milestone_id") @Nullable Long milestoneId,
            @JsonProperty("created_at") @NonNull String createdAt,
            @JsonProperty("updated_at") @NonNull String updatedAt,
            @JsonProperty("closed_at") @Nullable String closedAt,
            @JsonProperty("merged_at") @Nullable String mergedAt,
            @NonNull String url,
            @JsonProperty("last_commit") @Nullable LastCommit lastCommit,
            @JsonProperty("merge_commit_sha") @Nullable String mergeCommitSha,
            // The head before this update; GitLab sends it only when the update pushed commits.
            @Nullable String oldrev,
            // True when GitLab itself acted, such as resetting approvals after a push; the webhook's user did not.
            @Nullable Boolean system,
            // What GitLab did, sent only with system: approvals_reset_on_push or code_owner_approvals_reset_on_push.
            @JsonProperty("system_action") @Nullable String systemAction) {

        /**
         * Whether GitLab sent this webhook for its own act rather than its user's.
         *
         * @see <a href="https://docs.gitlab.com/user/project/integrations/webhook_events/#system-initiated-merge-request-events">GitLab
         *     system-initiated merge request events</a>
         */
        public boolean isSystemInitiated() {
            return Boolean.TRUE.equals(system);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LastCommit(
            @NonNull String id,
            @Nullable String message,
            @Nullable String title) {}

    public boolean isConfidential() {
        return "confidential_merge_request".equals(eventType);
    }

    public GitLabEventAction actionType() {
        if (objectAttributes == null || objectAttributes.action() == null) {
            return GitLabEventAction.UNKNOWN;
        }
        return GitLabEventAction.fromString(objectAttributes.action());
    }
}
