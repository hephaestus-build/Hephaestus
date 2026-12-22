package de.tum.cit.aet.hephaestus.work.scm.github.installation;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.AbstractIntegrationMessageHandler;
import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.RepositorySnapshot;
import de.tum.cit.aet.hephaestus.connections.scm.github.GitHubEventType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.dto.GitHubInstallationRepositoriesEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.dto.GitHubRepositoryRefDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.workspace.GitHubWorkspaceProvisioningAdapter;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService.RepositoryRemoval;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Handles GitHub installation_repositories webhook events.
 * <p>
 * When repositories are added to or removed from a GitHub App installation,
 * this handler updates the monitored repositories.
 */
@Component
@ConditionalOnServerRole
public class GitHubInstallationRepositoriesMessageHandler
        extends AbstractIntegrationMessageHandler<GitHubInstallationRepositoriesEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationRepositoriesMessageHandler.class);

    private final GitHubWorkspaceProvisioningAdapter provisioning;

    GitHubInstallationRepositoriesMessageHandler(
            EventPayloadDeserializer deserializer,
            GitHubWorkspaceProvisioningAdapter provisioning,
            TransactionTemplate transactionTemplate) {
        super(
                IntegrationKind.GITHUB,
                "installation." + GitHubEventType.INSTALLATION_REPOSITORIES.getValue(),
                GitHubInstallationRepositoriesEventDTO.class,
                deserializer,
                transactionTemplate);
        this.provisioning = provisioning;
    }

    @Override
    protected void dispatchEvent(GitHubInstallationRepositoriesEventDTO event, Instant arrivedAt) {
        handleOnce(() -> handleEvent(event, arrivedAt));
    }

    @Override
    protected void handleEvent(GitHubInstallationRepositoriesEventDTO event) {
        handleEvent(event, Instant.EPOCH);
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
            provisioning.onRepositoriesRemoved(installationId, removedNames);
            log.info(
                    "Removed repositories from installation: installationId={}, repoCount={}",
                    installationId,
                    removedNames.size());
        }

        if (!added.isEmpty()) {
            List<RepositorySnapshot> addedSnapshots = added.stream()
                    .map(ref -> new RepositorySnapshot(
                            Objects.requireNonNull(ref.id()), ref.fullName(), ref.name(), ref.isPrivate(), arrivedAt))
                    .toList();
            provisioning.onRepositoriesAdded(installationId, addedSnapshots);
            log.info(
                    "Added repositories to installation: installationId={}, repoCount={}",
                    installationId,
                    addedSnapshots.size());
        }
    }
}
