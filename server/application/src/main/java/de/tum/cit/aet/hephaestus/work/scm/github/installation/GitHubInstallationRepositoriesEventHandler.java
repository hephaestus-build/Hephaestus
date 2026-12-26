package de.tum.cit.aet.hephaestus.work.scm.github.installation;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.FirstRepository;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.dto.GitHubInstallationRepositoriesEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.dto.GitHubRepositoryRefDTO;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService.RepositoryRemoval;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Handles GitHub installation_repositories webhook events.
 * <p>
 * When repositories are added to or removed from a GitHub App installation,
 * this handler updates the monitored repositories.
 */
@Component
@ConditionalOnServerRole
public class GitHubInstallationRepositoriesEventHandler
        implements ProviderEventHandler<GitHubInstallationRepositoriesEventDTO> {
    private static final EventTypeKey KEY = new EventTypeKey(
            IntegrationKind.GITHUB, "installation." + GitHubEventType.INSTALLATION_REPOSITORIES.getValue());

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationRepositoriesEventHandler.class);

    private final GitHubInstalledRepositories installed;
    private final WorkspaceRepositoryMonitorService monitors;

    GitHubInstallationRepositoriesEventHandler(
            GitHubInstalledRepositories installed, WorkspaceRepositoryMonitorService monitors) {
        this.installed = installed;
        this.monitors = monitors;
    }

    @Override
    public EventTypeKey key() {
        return KEY;
    }

    @Override
    public Class<GitHubInstallationRepositoriesEventDTO> payloadType() {
        return GitHubInstallationRepositoriesEventDTO.class;
    }

    @Override
    public void handle(GitHubInstallationRepositoriesEventDTO event, EventAttempt attempt) {
        attempt.once(() -> handleEvent(event, attempt.stored().receivedAt()));
    }

    private void handleEvent(GitHubInstallationRepositoriesEventDTO event, Instant arrivedAt) {
        var installation = event.installation();

        if (installation == null) {
            log.warn("Received installation_repositories event with missing data: action={}", event.action());
            return;
        }

        List<GitHubRepositoryRefDTO> added = event.repositoriesAdded() != null ? event.repositoriesAdded() : List.of();
        List<GitHubRepositoryRefDTO> removed =
                event.repositoriesRemoved() != null ? event.repositoriesRemoved() : List.of();

        log.debug(
                "Received installation_repositories event: action={}, installationId={}, addedCount={}, removedCount={}",
                event.action(),
                installation.id(),
                added.size(),
                removed.size());

        long installationId = installation.id();

        // The removed repositories come first: a removal takes its locks before the rows of a mirrored repository and
        // its monitors, and an addition writes those rows.
        if (!removed.isEmpty()) {
            List<RepositoryRemoval> removedNames = removed.stream()
                    .map(ref -> new RepositoryRemoval(ref.id(), ref.fullName()))
                    .toList();
            monitors.removeRepositoryMonitorsForInstallation(installationId, removedNames);
            log.info(
                    "Removed repositories from installation: installationId={}, repoCount={}",
                    installationId,
                    removedNames.size());
        }

        if (!added.isEmpty()) {
            List<FirstRepository> addedSnapshots = added.stream()
                    .map(ref -> new FirstRepository(
                            Objects.requireNonNull(ref.id()), ref.fullName(), ref.name(), ref.isPrivate(), arrivedAt))
                    .toList();
            installed.add(installationId, addedSnapshots);
            log.info(
                    "Added repositories to installation: installationId={}, repoCount={}",
                    installationId,
                    addedSnapshots.size());
        }
    }
}
