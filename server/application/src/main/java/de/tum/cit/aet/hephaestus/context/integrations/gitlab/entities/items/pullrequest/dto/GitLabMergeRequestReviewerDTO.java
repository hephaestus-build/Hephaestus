package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookUser;
import org.jspecify.annotations.Nullable;

/**
 * A reviewer in a merge request webhook payload, with where their review stands: {@code unreviewed},
 * {@code review_started}, {@code reviewed}, {@code requested_changes}, {@code approved} or {@code unapproved}. GitLab
 * before 18.6 sends no state: its webhooks list reviewers by {@code User#hook_attrs} alone.
 *
 * @see <a href="https://docs.gitlab.com/user/project/integrations/webhook_events/#merge-request-events">GitLab
 *     merge request events</a>
 * @see <a href="https://gitlab.com/gitlab-org/gitlab/-/blob/v18.4.0-ee/lib/gitlab/data_builder/issuable.rb#L31">GitLab
 *     18.4: reviewers without a state</a>
 * @see <a href="https://gitlab.com/gitlab-org/gitlab/-/blob/v18.6.0-ee/app/models/concerns/issuable.rb#L589-597">GitLab
 *     18.6: reviewers with their state</a>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GitLabMergeRequestReviewerDTO(
        @Nullable Long id,
        @Nullable String username,
        @Nullable String name,
        @JsonProperty("avatar_url") @Nullable String avatarUrl,
        @Nullable String email,
        @Nullable String state,
        @JsonProperty("re_requested") @Nullable Boolean reRequested) {

    public GitLabWebhookUser user() {
        return new GitLabWebhookUser(id, username, name, avatarUrl, email);
    }
}
