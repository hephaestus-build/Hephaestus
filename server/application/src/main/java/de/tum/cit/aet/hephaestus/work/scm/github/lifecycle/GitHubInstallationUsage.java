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
class GitHubInstallationUsage {
    static final String PROVIDER_UNINSTALLED = "PROVIDER_UNINSTALLED";

    private final ConnectionQueries connections;
    private final ConnectionQueries.SourceRemoval removals;

    boolean endsWorkspace(long workspaceId, long installationId) {
        return removals.endsWorkspaceSource(
                ref(workspaceId, installationId), PROVIDER_UNINSTALLED, correlation(installationId));
    }

    /** Whether GitHub's reports on the installation apply to the workspace: its connection waits for no person. */
    boolean appliesTo(long workspaceId, long installationId) {
        return connections
                .findReferenced(ref(workspaceId, installationId))
                .filter(connection -> connection.state().admitsAutomaticBind())
                .isPresent();
    }

    boolean isDisconnected(long workspaceId, long installationId) {
        return connections
                .findReferenced(ref(workspaceId, installationId))
                .filter(connection -> connection.state() == IntegrationState.UNINSTALLED)
                .isPresent();
    }

    boolean hasActiveConnection(long workspaceId) {
        return connections.hasConnectionInState(workspaceId, IntegrationKind.GITHUB, IntegrationState.ACTIVE);
    }

    static IntegrationRef ref(long workspaceId, long installationId) {
        return new IntegrationRef(IntegrationKind.GITHUB, workspaceId, Long.toString(installationId));
    }

    static String correlation(long installationId) {
        return "provider-uninstall-github-" + installationId;
    }
}
