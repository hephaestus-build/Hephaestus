package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubWebhookEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.dto.GitHubRepositoryRefDTO;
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
    @Override
    public @Nullable GitHubRepositoryRefDTO repository() {
        return null; // This event covers multiple repositories
    }

    /** The installation whose repositories changed. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GitHubInstallationRefDTO(
            @JsonProperty("id") Long id) {}
}
