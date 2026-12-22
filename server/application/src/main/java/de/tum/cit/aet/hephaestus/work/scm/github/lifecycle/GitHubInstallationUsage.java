package de.tum.cit.aet.hephaestus.work.scm.github.lifecycle;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The last holder can be a disconnected workspace. Only a source still in use or its own redelivery can end it. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitHubInstallationUsage {
    static final String PROVIDER_UNINSTALLED = "PROVIDER_UNINSTALLED";

    private final ConnectionQueries connections;
    private final ConnectionQueries.SourceRemoval removals;

    boolean endsWorkspace(long workspaceId, long installationId) {
        return removals.endsWorkspaceSource(
                ref(workspaceId, installationId), PROVIDER_UNINSTALLED, correlation(installationId));
    }

    /** Whether the connection of the installation is active or can become active without a person. */
    boolean bindsAutomatically(long workspaceId, long installationId) {
        return connections
                .findReferenced(ref(workspaceId, installationId))
                .filter(connection -> connection.state().admitsAutomaticBind())
                .isPresent();
    }

    /**
     * Whether GitHub's reports on the installation change the workspace. An admin's suspension keeps the installation
     * with the workspace. A disconnect, or another active connection, ends that.
     */
    public boolean appliesTo(long workspaceId, long installationId) {
        return speaksForWorkspace(workspaceId, installationId, false);
    }

    /**
     * Whether GitHub's release of the installation ends the workspace's pause. A disconnected installation can have
     * caused it earlier, so it releases the pause while no other connection can have one.
     */
    boolean releasesPause(long workspaceId, long installationId) {
        return speaksForWorkspace(workspaceId, installationId, true);
    }

    /** One read of all connections: if an admin resumes this one meanwhile, it must not look like another. */
    private boolean speaksForWorkspace(long workspaceId, long installationId, boolean alsoDisconnected) {
        String key = Long.toString(installationId);
        var rows = connections.findByWorkspaceId(workspaceId).stream()
                .filter(connection -> connection.kind() == IntegrationKind.GITHUB)
                .toList();
        var own = rows.stream()
                .filter(connection -> key.equals(connection.instanceKey()))
                .findFirst();
        if (own.isEmpty()) return false;
        boolean disconnected = own.get().state() == IntegrationState.UNINSTALLED;
        if (disconnected && !alsoDisconnected) return false;
        return rows.stream()
                .filter(connection -> !key.equals(connection.instanceKey()))
                .noneMatch(other -> other.state() == IntegrationState.ACTIVE
                        || (disconnected && other.state() == IntegrationState.SUSPENDED));
    }

    static IntegrationRef ref(long workspaceId, long installationId) {
        return new IntegrationRef(IntegrationKind.GITHUB, workspaceId, Long.toString(installationId));
    }

    static String correlation(long installationId) {
        return "provider-uninstall-github-" + installationId;
    }
}
