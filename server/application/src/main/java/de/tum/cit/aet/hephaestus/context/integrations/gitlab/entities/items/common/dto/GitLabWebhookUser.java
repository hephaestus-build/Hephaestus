package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

/**
 * Shared DTO for GitLab webhook user objects.
 * <p>
 * GitLab webhooks embed user data in various event types (issues, merge requests, notes).
 * This record captures the common user fields shared across all event types.
 *
 * @param id        the GitLab user database ID
 * @param username  the user's login name
 * @param name      the user's display name
 * @param avatarUrl the user's avatar URL
 * @param email     the user's email (may be null depending on privacy settings)
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GitLabWebhookUser(
        @Nullable Long id,
        @Nullable String username,
        @Nullable String name,
        @JsonProperty("avatar_url") @Nullable String avatarUrl,
        @Nullable String email) {}
