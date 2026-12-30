package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.work.spi.StoppedRepositories;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceBoundPurge;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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

    @Override
    @Transactional(readOnly = true)
    public List<Stop> stopped(long workspaceId, long connectionId, IdentityProviderType type, String serverUrl) {
        owners.ofWorkspaceJob(workspaceId);
        return repositories.findStopped(workspaceId, provider(type, serverUrl), connectionId).stream()
                .map(row -> new Stop(row.nativeId(), row.receipt()))
                .toList();
    }

    @Override
    public void stop(
            long workspaceId,
            long connectionId,
            IdentityProviderType type,
            String serverUrl,
            long nativeId,
            @Nullable UUID receipt) {
        owners.ofWorkspaceJob(workspaceId);
        repositories.stop(workspaceId, provider(type, serverUrl), connectionId, nativeId, receipt);
    }

    @Override
    public void include(
            long workspaceId, long connectionId, IdentityProviderType type, String serverUrl, long nativeId) {
        owners.ofWorkspaceJob(workspaceId);
        long providerId = provider(type, serverUrl);
        repositories.include(workspaceId, providerId, connectionId, nativeId);
        repositories.overrideUnassigned(workspaceId, providerId, connectionId, nativeId);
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
