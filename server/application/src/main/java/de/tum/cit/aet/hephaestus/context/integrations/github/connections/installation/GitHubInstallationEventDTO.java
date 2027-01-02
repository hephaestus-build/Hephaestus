package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubInstallationAction;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * DTO for GitHub installation webhook events.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GitHubInstallationEventDTO(
        @JsonProperty("action") String action,
        @JsonProperty("installation") @Nullable GitHubInstallationDTO installation,
        @JsonProperty("repositories") @Nullable List<GitHubInstalledRepositoryDTO> repositories) {
    public GitHubInstallationAction.Installation actionType() {
        return GitHubInstallationAction.Installation.fromString(action);
    }

    /**
     * DTO for the installation within the event.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GitHubInstallationDTO(
            @JsonProperty("id") Long id,
            @JsonProperty("app_id") Long appId,
            @JsonProperty("target_type") String targetType,
            @JsonProperty("permissions") Object permissions,
            @JsonProperty("events") List<String> events,
            @JsonProperty("account") GitHubAccountDTO account,
            @JsonProperty("html_url") @Nullable String htmlUrl) {}

    /**
     * DTO for the account (user or org) the app is installed on.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GitHubAccountDTO(
            @JsonProperty("id") Long id,
            @JsonProperty("login") String login,
            @JsonProperty("type") String type,
            @JsonProperty("avatar_url") String avatarUrl) {}

    /** A repository that GitHub lists when the App is installed on selected repositories. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GitHubInstalledRepositoryDTO(
            @JsonProperty("id") @Nullable Long id,
            @JsonProperty("name") String name,
            @JsonProperty("full_name") String fullName,
            @JsonProperty("private") boolean isPrivate) {}
}
