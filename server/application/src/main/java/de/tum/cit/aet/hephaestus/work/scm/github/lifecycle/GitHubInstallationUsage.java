package de.tum.cit.aet.hephaestus.work.scm.github.lifecycle;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** What GitHub's reports on an installation may change. The last holder can be a disconnected workspace. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubInstallationUsage {
    private final ConnectionQueries connections;

    /** The connection of the installation, if it is active. One that ended waits for a person. */
    Optional<Long> activeConnection(long workspaceId, long installationId) {
        return connections
                .findByProviderAccountId(workspaceId, IntegrationKind.GITHUB, Long.toString(installationId))
                .filter(connection -> connection.state() == ConnectionState.ACTIVE)
                .map(ConnectionView::id);
    }

    /**
     * Whether GitHub's reports on the installation change the workspace. A disconnect, or another active source control
     * connection, ends that.
     */
    boolean appliesTo(long workspaceId, long installationId) {
        var rows = connections.findByWorkspaceId(workspaceId);
        return own(rows, installationId)
                .filter(own -> own.state() == ConnectionState.ACTIVE)
                .filter(own -> rows.stream()
                        .filter(other -> other.id() != own.id())
                        .filter(other -> other.kind().family() == IntegrationFamily.SCM)
                        .noneMatch(other -> other.state() == ConnectionState.ACTIVE))
                .isPresent();
    }

    /**
     * Whether GitHub's release of the installation ends the workspace's pause. A disconnected installation can have
     * caused it earlier, so it releases the pause while no other connection can have one. GitHub is the only provider
     * that pauses a workspace, so only its other connections count.
     */
    boolean releasesPause(long workspaceId, long installationId) {
        var rows = connections.findByWorkspaceId(workspaceId);
        return own(rows, installationId)
                .filter(own -> rows.stream()
                        .filter(other -> other.id() != own.id())
                        .filter(other -> other.kind() == IntegrationKind.GITHUB)
                        .noneMatch(other -> other.state() == ConnectionState.ACTIVE))
                .isPresent();
    }

    /** From one read of all connections: if a person connects this one meanwhile, it must not look like another. */
    private static Optional<ConnectionView> own(List<ConnectionView> rows, long installationId) {
        return rows.stream()
                .filter(row -> row.kind() == IntegrationKind.GITHUB)
                .filter(row -> Long.toString(installationId).equals(row.providerAccountId()))
                .findFirst();
    }
}
