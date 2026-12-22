package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.InstallationTokenProvider;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import org.springframework.stereotype.Component;

/**
 * Exposes the {@link InstallationTokenProvider} SPI on top of the connection registry: one read of the workspace's
 * active SCM connection, whose configuration and credential decide the rest, and one of its lifecycle status.
 */
@Component
public class WorkspaceInstallationTokenProvider implements InstallationTokenProvider {

    private final ActiveWorkspaceIds workspaces;
    private final ActiveScmConnections activeScm;

    public WorkspaceInstallationTokenProvider(ActiveWorkspaceIds workspaces, ActiveScmConnections activeScm) {
        this.workspaces = workspaces;
        this.activeScm = activeScm;
    }

    @Override
    public ScmConnection connection(Long scopeId, IntegrationKind kind) {
        return activeScm
                .settings(scopeId, kind)
                .map(WorkspaceInstallationTokenProvider::normalize)
                .orElse(ScmConnection.NONE);
    }

    @Override
    public ScmAccess access(Long scopeId, IntegrationKind kind) {
        return activeScm
                .withToken(scopeId)
                .filter(scm -> scm.kind() == kind)
                .map(scm -> new ScmAccess(
                        true,
                        normalize(scm.connection()),
                        scm.bearer() == null ? null : scm.bearer().token()))
                // Only an active scope may call the provider, so an inactive one gets no connection either.
                .orElseGet(() -> new ScmAccess(workspaces.isActive(scopeId), ScmConnection.NONE, null));
    }

    private static ScmConnection normalize(ScmConnection connection) {
        return connection.serverUrl() != null && connection.serverUrl().isBlank()
                ? new ScmConnection(connection.authMode(), connection.installationId(), null)
                : connection;
    }
}
