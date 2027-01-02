package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.contract.FirstRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService.RepositoryRemoval;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.dto.GitHubInstallationRepositoriesEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.dto.GitHubRepositoryRefDTO;
import de.tum.cit.aet.hephaestus.context.sync.events.WorkEventHandling;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
        extends WorkEventHandling<GitHubInstallationRepositoriesEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationRepositoriesEventHandler.class);

    private final GitHubInstalledRepositories installed;
    private final WorkspaceRepositoryMonitorService monitors;

    GitHubInstallationRepositoriesEventHandler(
            GitHubInstalledRepositories installed, WorkspaceRepositoryMonitorService monitors) {
        this.installed = installed;
        this.monitors = monitors;
    }

    @Override
    public String tool() {
        return "github";
    }

    @Override
    public String eventName() {
        return "installation.installation_repositories";
    }

    @Override
    protected Class<GitHubInstallationRepositoriesEventDTO> payloadType() {
        return GitHubInstallationRepositoriesEventDTO.class;
    }

    @Override
    protected void handlePayload(Event delivery, GitHubInstallationRepositoriesEventDTO event, EventSteps attempt) {
        writeOnce(attempt, () -> handleEvent(delivery, event, delivery.receivedAt()));
    }

    private void handleEvent(Event delivery, GitHubInstallationRepositoriesEventDTO event, Instant arrivedAt) {
        Long workspaceId = delivery.workspaceId();
        Long connectionId = delivery.connectionId();
        if (workspaceId == null || connectionId == null) return;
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
            monitors.removeRepositoryMonitorsForInstallation(workspaceId, connectionId, installationId, removedNames);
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
            installed.add(workspaceId, connectionId, installationId, addedSnapshots);
            log.info(
                    "Added repositories to installation: installationId={}, repoCount={}",
                    installationId,
                    addedSnapshots.size());
        }
    }
}
