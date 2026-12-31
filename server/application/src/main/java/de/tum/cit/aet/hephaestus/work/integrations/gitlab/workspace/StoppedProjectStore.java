package de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.ActiveGitLabStops.Stop;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceBoundPurge;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The projects that a workspace stopped on a GitLab server. A stop outlives the project's mirror and the connection to
 * the server. Each change joins the caller's transaction, which holds the row of the connection first, so that a stop,
 * an add, a discovery and a removal of kept work wait for each other.
 *
 * <p>Row security shows a stop only to its workspace. Each method binds that workspace itself, so a caller that forgot to
 * bind it never reads "nothing is stopped".
 */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
@OwnerScope.StoredOwnerOperation
class StoppedProjectStore implements WorkspaceBoundPurge {
    private final StoppedProjectRepository projects;
    private final IdentityProviderLookup providers;
    private final OwnerScope owners;

    /** Empty when nothing is stopped on the server. The text of {@code serverUrl} must be the registered one. */
    @Transactional(readOnly = true)
    public List<Stop> stopped(long workspaceId, long connectionId, String serverUrl) {
        owners.ofWorkspaceJob(workspaceId);
        return projects.findStopped(workspaceId, provider(serverUrl), connectionId).stream()
                .map(row -> new Stop(row.nativeId(), row.receipt()))
                .toList();
    }

    /** Stops the project under a new receipt, which replaces an earlier one. */
    public void stop(
            long workspaceId,
            long connectionId,
            String serverUrl,
            long nativeId,
            @Nullable UUID receipt) {
        owners.ofWorkspaceJob(workspaceId);
        projects.stop(workspaceId, provider(serverUrl), connectionId, nativeId, receipt);
    }

    /** Ends the stop and its receipt. */
    public void include(
            long workspaceId, long connectionId, String serverUrl, long nativeId) {
        owners.ofWorkspaceJob(workspaceId);
        long providerId = provider(serverUrl);
        projects.include(workspaceId, providerId, connectionId, nativeId);
        projects.overrideUnassigned(workspaceId, providerId, connectionId, nativeId);
    }

    /** The purge keeps the row of the workspace, so no foreign key removes its stops. */
    @Override
    public void deleteBoundRows(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        projects.deleteAllByWorkspaceId(workspaceId);
    }

    /** The activation of a connection registers its server under the same text. */
    private long provider(String serverUrl) {
        return providers
                .findId(IdentityProviderType.GITLAB, serverUrl)
                .orElseThrow(() -> new IllegalStateException(
                        "The server of the active connection is not registered"));
    }
}
