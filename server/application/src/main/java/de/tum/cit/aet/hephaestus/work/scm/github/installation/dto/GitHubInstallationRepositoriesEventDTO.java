package de.tum.cit.aet.hephaestus.work.scm.github.installation.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationAction;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubWebhookEvent;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.dto.GitHubRepositoryRefDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.user.dto.GitHubUserDTO;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * DTO for GitHub installation_repositories webhook events.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GitHubInstallationRepositoriesEventDTO(
        @JsonProperty("action") String action,
        @JsonProperty("installation") @Nullable GitHubInstallationRefDTO installation,
        @JsonProperty("repositories_added") @Nullable List<GitHubRepositoryRefDTO> repositoriesAdded,
        @JsonProperty("repositories_removed") @Nullable List<GitHubRepositoryRefDTO> repositoriesRemoved,
        @JsonProperty("sender") @Nullable GitHubUserDTO sender)
        implements GitHubWebhookEvent {
    public GitHubInstallationAction.InstallationRepositories actionType() {
        return GitHubInstallationAction.InstallationRepositories.fromString(action);
    }

    @Override
    public @Nullable GitHubRepositoryRefDTO repository() {
        return null; // This event covers multiple repositories
    }

    /** The installation whose repositories changed. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GitHubInstallationRefDTO(
            @JsonProperty("id") Long id) {}
}
