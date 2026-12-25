package de.tum.cit.aet.hephaestus.work.scm.github.installation.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationAction;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubWebhookEvent;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.dto.GitHubRepositoryRefDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.user.dto.GitHubUserDTO;
import org.jspecify.annotations.Nullable;

/**
 * DTO for GitHub installation_target webhook events.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GitHubInstallationTargetEventDTO(
        @JsonProperty("action") String action,
        @JsonProperty("installation") @Nullable GitHubInstallationRefDTO installation,
        @JsonProperty("account") @Nullable GitHubAccountDTO account,
        @JsonProperty("target_type") String targetType,
        @JsonProperty("changes") @Nullable Changes changes,
        @JsonProperty("sender") @Nullable GitHubUserDTO sender)
        implements GitHubWebhookEvent {
    public GitHubInstallationAction.InstallationTarget actionType() {
        return GitHubInstallationAction.InstallationTarget.fromString(action);
    }

    @Override
    public @Nullable GitHubRepositoryRefDTO repository() {
        return null;
    }

    /** The installation on the renamed account. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GitHubInstallationRefDTO(
            @JsonProperty("id") Long id) {}

    /** The renamed account. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GitHubAccountDTO(
            @JsonProperty("id") @Nullable Long id,
            @JsonProperty("login") @Nullable String login) {}

    /**
     * Changes object for rename events.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Changes(@JsonProperty("login") LoginChange login) {}

    /**
     * Login change details.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LoginChange(@JsonProperty("from") String from) {}
}
