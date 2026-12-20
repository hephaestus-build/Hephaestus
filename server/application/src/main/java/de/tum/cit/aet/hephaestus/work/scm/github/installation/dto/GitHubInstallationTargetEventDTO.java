package de.tum.cit.aet.hephaestus.work.scm.github.installation.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.connections.scm.github.common.GitHubEventAction;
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
        @JsonProperty("installation") GitHubInstallationEventDTO.@Nullable GitHubInstallationDTO installation,
        @JsonProperty("account") GitHubInstallationEventDTO.@Nullable GitHubAccountDTO account,
        @JsonProperty("target_type") String targetType,
        @JsonProperty("changes") @Nullable Changes changes,
        @JsonProperty("sender") @Nullable GitHubUserDTO sender)
        implements GitHubWebhookEvent {
    @Override
    public GitHubEventAction.InstallationTarget actionType() {
        return GitHubEventAction.InstallationTarget.fromString(action);
    }

    @Override
    public @Nullable GitHubRepositoryRefDTO repository() {
        return null;
    }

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
