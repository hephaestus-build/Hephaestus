package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.workspaces.event.StoppedRepositoriesChangedEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.StoppedRepositories;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceBoundPurge;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Row security shows a stop only to its workspace. Each method binds that workspace itself, so a caller that forgot to
 * bind it never reads "nothing is stopped".
 */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
@OwnerScope.StoredOwnerOperation
class WorkspaceStoppedRepositories implements StoppedRepositories, WorkspaceBoundPurge {
    private final StoppedRepositoryRepository repositories;
    private final IdentityProviderLookup providers;
    private final OwnerScope owners;
    private final ApplicationEventPublisher events;

    @Override
    @Transactional(readOnly = true)
    public List<Stop> stopped(long workspaceId, IdentityProviderType type, String serverUrl) {
        owners.ofWorkspaceJob(workspaceId);
        var stopped = repositories.findStopped(workspaceId);
        // Most workspaces stop nothing, and discovery asks for each project.
        if (stopped.isEmpty()) return List.of();
        long providerId = provider(type, serverUrl);
        return stopped.stream()
                .filter(row -> row.providerId() == providerId)
                .map(row -> new Stop(row.nativeId(), row.receipt()))
                .toList();
    }

    @Override
    public void stop(
            long workspaceId, IdentityProviderType type, String serverUrl, long nativeId, @Nullable UUID receipt) {
        owners.ofWorkspaceJob(workspaceId);
        repositories.stop(workspaceId, provider(type, serverUrl), nativeId, receipt);
        events.publishEvent(new StoppedRepositoriesChangedEvent(workspaceId));
    }

    @Override
    public void include(long workspaceId, IdentityProviderType type, String serverUrl, long nativeId) {
        owners.ofWorkspaceJob(workspaceId);
        repositories.include(workspaceId, provider(type, serverUrl), nativeId);
        events.publishEvent(new StoppedRepositoriesChangedEvent(workspaceId));
    }

    /** The purge keeps the row of the workspace, so no foreign key removes its stops. */
    @Override
    public void deleteBoundRows(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        repositories.deleteAllByWorkspaceId(workspaceId);
    }

    /** The activation of a connection registers its server under the same text. */
    private long provider(IdentityProviderType type, String serverUrl) {
        return providers
                .findId(type, serverUrl)
                .orElseThrow(() -> new IllegalStateException(
                        "The server of the active connection is not registered: type=" + type));
    }
}
